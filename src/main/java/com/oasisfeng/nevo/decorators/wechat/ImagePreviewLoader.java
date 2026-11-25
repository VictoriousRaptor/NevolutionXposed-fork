package com.oasisfeng.nevo.decorators.wechat;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.Log;
import android.widget.RemoteViews;
import androidx.core.app.NotificationCompat;
import com.oasisfeng.nevo.sdk.NevoDecoratorService;
import com.oasisfeng.nevo.xposed.BuildConfig;
import com.oasisfeng.nevo.xposed.R;
import com.oasisfeng.nevo.xposed.compat.XposedBridge;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Decodes private WeChat files in WeChat and transports a bounded bitmap, not a private file URI. */
final class ImagePreviewLoader {
	static final String TOKEN = "nevo.wechat.imageRequest";
	private static final String READY = "nevo.wechat.imageReady";
	private static final String NOTIFICATION_TOKEN = "nevo.wechat.imageNotificationToken";
	static final String IMAGE_MESSAGE_ID = "nevo.wechat.imageMessageServerId";
	private static final AtomicLong SEQUENCE = new AtomicLong(SystemClock.elapsedRealtimeNanos());
	private final Handler main = new Handler(Looper.getMainLooper());
	private final WeChatImageEvents events;
	private final WeChatImageDownloader largePreview = new WeChatImageDownloader();
	private final CandidateCache wxgfCache = new CandidateCache();
	private final ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1, runnable -> {
		Thread thread = new Thread(runnable, "NX-image-preview");
		thread.setDaemon(true);
		return thread;
	});
	ImagePreviewLoader(WeChatImageEvents events) {
		this.events = events;
		log("diagnostic_build", "revision=image-diag-2");
		worker.setKeepAliveTime(30, TimeUnit.SECONDS);
		worker.allowCoreThreadTimeOut(true);
		worker.setRemoveOnCancelPolicy(true);
	}
	void setLargePreviewEnabled(boolean enabled) { largePreviewEnabled = enabled; }
	void setWaitMillis(int value) { waitMillis = value; }
	void installLargePreview(Context context, ClassLoader loader, WeChatProfileSelector selector, WeChatProfileSelector.Cache cache) {
		if (largePreviewEnabled) largePreview.install(context, loader, selector, cache);
	}
	private final Map<String, Request> pending = new ConcurrentHashMap<>();
	// Published previews stay a short while so later messages in the same conversation keep the image.
	private final Map<String, Preview> previews = new ConcurrentHashMap<>();
	// Accessed only by the worker; one candidate must never be assigned to two notifications.
	private final LinkedHashMap<String, Long> claimed = new LinkedHashMap<>();
	private final Map<Long, Request> probes = new ConcurrentHashMap<>();
	private volatile boolean largePreviewEnabled;
	private volatile int waitMillis = ImagePreviewPolicy.DEFAULT_WAIT_MS;

	private static final long PREVIEW_KEEP_MS = 30000;
	private static final long PREVIEW_REATTACH_RETRY_MS = 150;
	private static final int PREVIEW_REATTACH_RETRIES = 4;
	private static final int PREVIEW_CACHE = 4;
	// Keep the total cache budget independent of the larger per-image decode budget.
	private static final long PREVIEW_CACHE_BYTES = 16L * 1024 * 1024;
	private static final long MAX_SOURCE_BYTES = 20L * 1024 * 1024;

	static boolean isPreview(Notification n) { return n.extras.getBoolean(READY); }
	static boolean isTracked(Notification n) { return n.extras.getLong(TOKEN) != 0; }
	static ImageNotificationIdentity notificationIdentity(Notification n) {
		return ImageNotificationIdentity.verified(n.extras.getBoolean(WeChatRecallEvents.VERIFIED_KEY),
				n.extras.getString(NotificationMessages.KEY), n.extras.getLong(NotificationMessages.SERVER_ID));
	}

	/** A recalled message must not leave a picture or allow its pending worker to publish again. */
	synchronized void discard(String tag, int id, Notification notification) {
		String key = id + ":" + tag;
		probes.values().removeIf(probe -> probe.key.equals(key));
		Request request = pending.remove(key);
		if (request != null) {
			wxgfCache.close(request.cacheOwner);
			if (request.future != null) request.future.cancel(false);
			largePreview.cancel(request.token);
		}
		previews.remove(key);
		clearPresentation(notification);
	}

	/** Cancel only image work belonging to the confirmed read generation, not a later image. */
	synchronized void discardRead(int id, Notification notification, long readToken) {
		discardReadTasks(id, readToken);
		clearReadPresentation(notification, readToken);
	}

	synchronized void discardReadTasks(int id, long readToken) {
		String prefix = id + ":";
		for (Request request : pending.values()) {
			if (!request.key.startsWith(prefix) || request.notificationToken == 0 || request.notificationToken > readToken) continue;
			if (pending.remove(request.key, request)) {
				wxgfCache.close(request.cacheOwner);
				if (request.future != null) request.future.cancel(false);
				largePreview.cancel(request.token);
				probes.remove(request.token);
			}
		}
		previews.entrySet().removeIf(entry -> entry.getKey().startsWith(prefix)
				&& entry.getValue().request.notificationToken != 0 && entry.getValue().request.notificationToken <= readToken);
		probes.entrySet().removeIf(entry -> entry.getValue().key.startsWith(prefix)
				&& entry.getValue().notificationToken != 0 && entry.getValue().notificationToken <= readToken);
	}

	static void clearReadPresentation(Notification notification, long readToken) {
		long origin = notification.extras.getLong(NOTIFICATION_TOKEN);
		if (origin != 0 && origin <= readToken) clearPresentation(notification);
	}

	private static void clearPresentation(Notification notification) {
		notification.extras.remove(TOKEN);
		notification.extras.remove(NOTIFICATION_TOKEN);
		notification.extras.remove(READY);
		notification.extras.remove(IMAGE_MESSAGE_ID);
		notification.extras.remove(Notification.EXTRA_PICTURE);
		notification.extras.remove(Notification.EXTRA_PICTURE_ICON);
		if (notification.bigContentView != null
				&& BuildConfig.APPLICATION_ID.equals(notification.bigContentView.getPackage())
				&& notification.bigContentView.getLayoutId() == R.layout.wechat_image_preview)
			notification.bigContentView = null;
		notification.extras.putString(Notification.EXTRA_TEMPLATE, NevoDecoratorService.TEMPLATE_MESSAGING);
	}

	/** Resolved lazily: WeChat answers the reply-intent probe asynchronously, shortly after the notification is rebuilt. */
	interface TalkerSource { String talker(); }

	private static void log(String stage, String detail) {
		if (BuildConfig.DEBUG) Log.i("WeChatDecorator", "NX_IMAGE stage=" + stage + " " + detail);
	}

	/**
	 * WeChat updates the whole conversation notification for every later message. Re-attach the preview only when the
	 * update still lists that exact image message, so the picture is never carried over to an unrelated notification.
	 */
	synchronized void keepPreview(Context context, NotificationManager manager, String tag, int id, Notification n, String talker,
			List<NotificationCompat.MessagingStyle.Message> messages) {
		if (context == null || talker == null || talker.isEmpty() || isPreview(n)) return;
		prunePreviews(SystemClock.elapsedRealtime());
		String key = id + ":" + tag;
		Request request = pending.get(key);
		Preview preview = previews.get(key);
		if (request == null && preview != null) request = preview.request;
		if (request == null) return;
		Notification previous = active(manager, tag, id);
		ImageEventIndex.Entry event = events.index.select(talker, request.identity, request.when, request.started, SystemClock.elapsedRealtime());
		boolean safe = ImageNotificationIdentity.continues(request.token, previous == null ? 0 : previous.extras.getLong(TOKEN),
				request.resolvedTalker, talker, request.eventKey, event == null ? null : event.key,
				request.messages, messageIdentity(messages), imageCount(messages));
		if (!safe) {
			pending.remove(key, request);
			probes.remove(request.token);
			wxgfCache.close(request.cacheOwner);
			if (request.future != null) request.future.cancel(false);
			largePreview.cancel(request.token);
			previews.remove(key);
			log("continuity_rejected", "request=" + request.token + " activeToken="
					+ (previous == null ? 0 : previous.extras.getLong(TOKEN)) + " images=" + imageCount(messages));
			return;
		}
		n.extras.putLong(TOKEN, request.token);
		n.extras.putLong(NOTIFICATION_TOKEN, request.notificationToken);
		log("continuity", "request=" + request.token + " pending=" + pending.containsKey(key));
		scheduleReattach(context, manager, tag, id, request);
	}

	/** Recheck after the source notification has left its notify hook; its final system commit follows Local.apply(). */
	private void scheduleReattach(Context context, NotificationManager manager, String tag, int id,
			Request request) {
		request.reattachRetries.restart(task -> main.postDelayed(task, PREVIEW_REATTACH_RETRY_MS), main::removeCallbacks, () -> {
			String key = id + ":" + tag;
			Preview preview = previews.get(key);
			if (preview != null && preview.request == request) reattach(context, manager, tag, id, preview);
			boolean pendingRequest = pending.get(key) == request;
			boolean cachedPreview = preview != null && preview.request == request
					&& SystemClock.elapsedRealtime() - preview.publishedAt < PREVIEW_KEEP_MS;
			return pendingRequest || cachedPreview;
		});
	}

	/** One retry chain per request; each source update replaces the queued callback and resets its window. */
	static final class ReattachRetries {
		private Runnable scheduled;

		synchronized void restart(Consumer<Runnable> post, Consumer<Runnable> remove, BooleanSupplier attempt) {
			if (scheduled != null) remove.accept(scheduled);
			scheduled = new Runnable() {
				private int remaining = PREVIEW_REATTACH_RETRIES;

				@Override public void run() {
					synchronized (ReattachRetries.this) {
						if (scheduled != this) return;
					}
					// Notification service calls must stay outside the scheduler monitor.
					boolean active = attempt.getAsBoolean();
					synchronized (ReattachRetries.this) {
						if (scheduled != this) return;
						if (active && --remaining > 0) post.accept(this);
						else scheduled = null;
					}
				}
			};
			post.accept(scheduled);
		}
	}

	private static int imageCount(List<NotificationCompat.MessagingStyle.Message> messages) {
		int count = 0;
		for (NotificationCompat.MessagingStyle.Message message : messages) {
			CharSequence text = message.getText();
			if (text != null && ("图片".contentEquals(text) || "[图片]".contentEquals(text))) count++;
		}
		return count;
	}

	private static List<String> messageIdentity(List<NotificationCompat.MessagingStyle.Message> messages) {
		List<String> result = new ArrayList<>();
		for (NotificationCompat.MessagingStyle.Message message : messages) {
			androidx.core.app.Person sender = message.getPerson();
			String person = sender == null ? "" : String.valueOf(sender.getKey()) + ":" + sender.getName();
			// Length prefix prevents separators in user text from creating ambiguous identities. Never logged.
			String text = String.valueOf(message.getText());
			result.add(message.getTimestamp() + ":" + person.length() + ":" + person + ":" + text.length() + ":" + text);
		}
		return result;
	}

	private static Notification active(NotificationManager manager, String tag, int id) {
		for (StatusBarNotification active : manager.getActiveNotifications())
			if (active.getId() == id && Objects.equals(active.getTag(), tag)) return active.getNotification();
		return null;
	}

	synchronized void request(Context context, NotificationManager manager, String tag, int id, Notification n, TalkerSource talker,
			List<NotificationCompat.MessagingStyle.Message> messages, ImageNotificationIdentity identity) {
		if (context == null || n.extras.containsKey(TOKEN)) return;
		if (!events.isAvailable()) { log("fallback", "reason=events_unavailable scans=0"); return; }
		String key = id + ":" + tag;
		Request old = pending.get(key);
		Notification previous = active(manager, tag, id);
		if (old != null && previous != null && previous.extras.getLong(TOKEN) == old.token
				&& Objects.equals(old.identity, identity)
				&& old.messages.equals(messageIdentity(messages)) && old.when == n.when
				&& Objects.equals(old.talker(), talker.talker()) && TextUtils.equals(old.title, n.extras.getCharSequence(Notification.EXTRA_TITLE))
				&& TextUtils.equals(old.text, n.extras.getCharSequence(Notification.EXTRA_TEXT))) {
			n.extras.putLong(TOKEN, old.token);
			n.extras.putLong(NOTIFICATION_TOKEN, old.notificationToken);
			return;
		}
		if (pending.size() >= 8 && !pending.containsKey(key)) { log("fallback", "reason=request_limit"); return; }
		if (worker.getQueue().size() >= 16) { log("fallback", "reason=queue_limit"); return; }
		if (old != null) {
			wxgfCache.close(old.cacheOwner);
			if (old.future != null) old.future.cancel(false);
			largePreview.cancel(old.token);
		}
		probes.values().removeIf(probe -> probe.key.equals(key));
		previews.remove(key);
		Request request = new Request(key, talker, n, messageIdentity(messages), waitMillis, identity);
		pending.put(key, request);
		n.extras.putLong(TOKEN, request.token);
		n.extras.putLong(NOTIFICATION_TOKEN, request.notificationToken);
		log("queued", "request=" + request.token + " id=" + id + " when=" + request.when + " waitMs=" + request.waitMillis);
		try {
			request.future = worker.schedule(() -> resolve(context, manager, tag, id, request), 0, TimeUnit.MILLISECONDS);
		} catch (RejectedExecutionException overloaded) {
			pending.remove(key, request);
			wxgfCache.close(request.cacheOwner);
			log("fallback", "request=" + request.token + " reason=queue_full");
		}
	}

	private void resolve(Context context, NotificationManager manager, String tag, int id, Request request) {
		if (pending.get(request.key) != request || request.publishing) return;
		try {
			String talker = request.talker();
			if (talker == null || talker.isEmpty()) { retryOrFinish(context, manager, tag, id, request, "talker_pending"); return; }
			ImageEventIndex.Entry event = events.index.select(talker, request.identity,
					request.when > 0 ? request.when : request.received, request.started, SystemClock.elapsedRealtime());
			if (event == null) {
				if (BuildConfig.DEBUG && (request.attempts == 0 || SystemClock.elapsedRealtime() >= request.deadline))
					log("selection_counts", "request=" + request.token + " "
						+ events.index.selectionCounts(talker, request.when > 0 ? request.when : request.received,
								request.started, SystemClock.elapsedRealtime()));
				retryOrFinish(context, manager, tag, id, request,
						request.identity == null ? "no_unique_message_event" : "verified_message_pending");
				return;
			}
			request.resolvedTalker = talker;
			if (request.eventKey != null && !request.eventKey.equals(event.key)) { finish(request, "event_changed"); return; }
			request.eventKey = event.key;
			request.deadline = Math.min(request.deadline,
					ImagePreviewPolicy.deadline(request.started, request.waitMillis, event.observed));
			request.probePaths = event.paths;
			startProbe(request);
			Long owner = claimed.get(event.key);
			if (owner != null && owner != request.token) { finish(request, "message_already_assigned"); return; }
			ImagePreviewPolicy.Size target = targetSize(context);
			Set<String> resolvedPaths = new HashSet<>();
			Scan scan = new Scan(null);
			if (largePreviewEnabled && event.msgSvrId > 0) {
				String midPath = events.midImagePath(event);
				if (midPath != null && !midPath.isEmpty())
					scan = scanCandidates(request, java.util.Collections.singletonList(
							new ImageEventIndex.Path(midPath, ImagePreviewPolicy.QUALITY_HD)), target, resolvedPaths, null);
			}
			boolean readableMidImage = scan.best != null;
			if (readableMidImage) log("mid_image_ready", "request=" + request.token);
			else scan = scanCandidates(request, event.paths, target, resolvedPaths, null);
			boolean largeCandidateConsidered = false;
			if (!readableMidImage && largePreviewEnabled && event.msgSvrId > 0
					&& (scan.best == null || ImagePreviewPolicy.shouldRequestNormalImage(scan.best.width,
							scan.best.height, scan.best.quality, target.width, target.height))) {
				long now = SystemClock.elapsedRealtime();
				if (request.largeRow == null && now >= request.largeNextLookupAt) {
					request.largeNextLookupAt = now + 200;
					WeChatImageDownloader.BaseRow row = largePreview.queryBaseRow(event.msgSvrId, talker);
					if (!request.largeLookupLogged || row != null) {
						request.largeLookupLogged = true;
						log("large_lookup", "request=" + request.token + " row=" + (row != null)
								+ " originalRowFollowed=false");
					}
					request.largeRow = row;
					request.largePaths = row != null && row.matchesEvent(event) && row.isComplete()
							? request.largeRow.paths() : null;
				}
				List<ImageEventIndex.Path> largePaths = request.largePaths;
				if (largePaths != null && !largePaths.isEmpty()) {
					largeCandidateConsidered = true;
					scan = scanCandidates(request, largePaths, target, resolvedPaths, scan.best);
				}
				if (request.largeRow != null && !request.largeSubmitAttempted
						&& (scan.best == null || ImagePreviewPolicy.shouldRequestNormalImage(scan.best.width,
								scan.best.height, scan.best.quality, target.width, target.height))) {
					WeChatImageDownloader.BaseRow row = request.largeRow;
					request.largeSubmitAttempted = true;
					largePreview.request(row, event, request.token,
							request.deadline, completedRow -> {
								if (completedRow != null) {
									request.largeDownloadComplete = true;
									request.largePaths = completedRow.paths();
								}
								try {
									request.future = worker.schedule(() -> resolve(context, manager, tag, id, request), 0, TimeUnit.MILLISECONDS);
								} catch (RejectedExecutionException ignored) {
									finish(request, "queue_full");
								}
							});
				}
			}
			Candidate best = scan.best;
			wxgfCache.retain(request.cacheOwner, best);
			int valid = scan.valid;
			if (!request.diagnosed) {
				request.diagnosed = true;
				log("resolved", "request=" + request.token + " paths=" + event.paths.size() + " valid=" + valid
						+ " target=" + target.width + "x" + target.height + " large=" + largeCandidateConsidered);
			}
			if (best == null) { retryOrFinish(context, manager, tag, id, request, "file_not_ready"); return; }
			long elapsed = SystemClock.elapsedRealtime() - request.started;
			int waitQuality = !largePreviewEnabled && best.quality == ImagePreviewPolicy.QUALITY_HD_THUMBNAIL
					? ImagePreviewPolicy.QUALITY_HD : best.quality;
			boolean waitForQuality = !readableMidImage && ImagePreviewPolicy.shouldWaitForQuality(best.width, best.height, waitQuality,
					target.width, target.height, elapsed, request.largeDownloadComplete, request.deadline - request.started);
			if (waitForQuality && retry(context, manager, tag, id, request, "waiting_for_quality")) return;
			Bitmap bitmap = decode(best);
			if (bitmap == null) {
				if (BuildConfig.DEBUG) log("decode_failed", "request=" + request.token + " quality=" + best.quality
						+ " fileChanged=" + (best.file.length() != best.size || best.file.lastModified() != best.modified));
				retryOrFinish(context, manager, tag, id, request, "decode_or_file_changed"); return;
			}
			wxgfCache.close(request.cacheOwner);
			request.publishing = true;
			claimed.put(event.key, request.token);
			while (claimed.size() > 64) claimed.remove(claimed.keySet().iterator().next());
			if (BuildConfig.DEBUG) {
				ImagePreviewPolicy.Size planned = ImagePreviewPolicy.decodeSize(best.width, best.height);
				int sample = ImagePreviewPolicy.sampleSize(best.width, best.height, planned.width, planned.height);
				log("decoded", "request=" + request.token + " source=message_event scans=0 mime=" + best.mime
						+ " quality=" + best.quality + " sourceSize=" + best.width + "x" + best.height + " sample=" + sample
						+ " output=" + bitmap.getWidth() + "x" + bitmap.getHeight()
						+ " bytes=" + bitmap.getAllocationByteCount() + " elapsedMs=" + (SystemClock.elapsedRealtime() - request.started));
			}
			main.post(() -> publish(context, manager, tag, id, request, bitmap));
		} catch (Exception | OutOfMemoryError failure) { finish(request, failure.getClass().getSimpleName()); }
	}

	private Scan scanCandidates(Request request, List<ImageEventIndex.Path> paths, ImagePreviewPolicy.Size target,
			Set<String> resolvedPaths, Candidate initial) {
		Scan scan = new Scan(initial);
		for (ImageEventIndex.Path path : paths) {
			String resolved;
			try { resolved = events.resolvePath(path.value); }
			catch (Exception failure) {
				candidateLog(request, path, "resolve_error=" + failure.getClass().getSimpleName());
				if (!request.pathFailureLogged) {
					request.pathFailureLogged = true;
					log("candidate_error", "request=" + request.token + " type=" + failure.getClass().getSimpleName());
				}
				continue;
			}
			if (resolved == null) { candidateLog(request, path, "reason=resolved_null"); continue; }
			if (!resolvedPaths.add(resolved)) { candidateLog(request, path, "reason=duplicate_resolved_path"); continue; }
			File file = new File(resolved);
			if (!file.isAbsolute()) { candidateLog(request, path, "reason=not_absolute"); continue; }
			long size = file.length(), modified = file.lastModified();
			String fileState = BuildConfig.DEBUG ? "exists=" + file.exists() + " regular=" + file.isFile()
					+ " readable=" + file.canRead() + " bytes=" + size : "";
			if (size <= 0 || size > MAX_SOURCE_BYTES || !file.isFile() || !file.canRead()) {
				if (BuildConfig.DEBUG) candidateLog(request, path, "reason=file_unavailable " + fileState);
				continue;
			}
			Candidate candidate = wxgfCache.get(request.cacheOwner, file, size, modified);
			if (candidate == null) {
				BitmapFactory.Options options = bounds(file);
				byte[] decodedBytes = null;
				if (largePreviewEnabled && (options.outWidth <= 0 || options.outHeight <= 0)) {
					decodedBytes = largePreview.decodeWxgf(file, size, modified);
					if (decodedBytes != null) options = bounds(decodedBytes);
				}
				if (BuildConfig.DEBUG) candidateLog(request, path, fileState + " source=" + options.outWidth + "x" + options.outHeight
						+ " mime=" + options.outMimeType + " wxgf=" + (decodedBytes != null));
				if (options.outWidth <= 0 || options.outHeight <= 0 || options.outMimeType == null
						|| !options.outMimeType.startsWith("image/")) continue;
				candidate = new Candidate(file, size, modified, options.outWidth, options.outHeight, options.outMimeType,
						path.quality, decodedBytes);
			} else if (candidate.quality != path.quality) {
				candidate = new Candidate(file, size, modified, candidate.width, candidate.height, candidate.mime,
						path.quality, candidate.decodedBytes);
			}
			scan.valid++;
			if (scan.best == null || ImagePreviewPolicy.isBetter(candidate.width, candidate.height, path.quality,
					scan.best.width, scan.best.height, scan.best.quality, target.width, target.height))
				scan.best = candidate;
		}
		return scan;
	}

	/** Debug-only observation outlives preview resolution, but cannot publish or initiate downloads. */
	private synchronized void startProbe(Request request) {
		if (!BuildConfig.DEBUG || !BuildConfig.IMAGE_DIAGNOSTICS || request.probeStarted
				|| pending.get(request.key) != request) return;
		request.probeStarted = true;
		if (probes.size() >= 8 || worker.getQueue().size() >= 16) return;
		probes.put(request.token, request);
		worker.schedule(() -> probe(request), 2, TimeUnit.SECONDS);
	}

	private void probe(Request request) {
		if (!BuildConfig.DEBUG || probes.get(request.token) != request) return;
		long now = SystemClock.elapsedRealtime();
		if (now - request.started >= 120000) {
			probes.remove(request.token);
			log("probe_finished", "request=" + request.token);
			return;
		}
		try {
			ImageEventIndex.Entry event = events.index.get(request.eventKey, now);
			if (event != null) request.probePaths = event.paths;
			for (ImageEventIndex.Path path : request.probePaths) {
				if (!request.probeStates.containsKey(path.value) && request.probeStates.size() >= 64) continue;
				String resolved = events.resolvePath(path.value);
				String state = "quality=" + path.quality + " resolved=" + (resolved != null);
				if (resolved != null) {
					File file = new File(resolved);
					if (!file.isAbsolute()) continue;
					long bytes = file.length();
					state += " exists=" + file.exists() + " readable=" + file.canRead() + " bytes=" + bytes;
					if (file.isFile() && file.canRead() && bytes > 0 && bytes <= MAX_SOURCE_BYTES) {
						BitmapFactory.Options info = bounds(file);
						state += " source=" + info.outWidth + "x" + info.outHeight;
					}
				}
				String previous = request.probeStates.put(path.value, state);
				if (!state.equals(previous)) {
					int candidate = new ArrayList<>(request.probeStates.keySet()).indexOf(path.value) + 1;
					log("path_probe", "request=" + request.token + " candidate=" + candidate + " " + state
							+ " elapsedMs=" + (now - request.started));
				}
			}
		} catch (Exception failure) {
			log("probe_failed", "request=" + request.token + " type=" + failure.getClass().getSimpleName());
			probes.remove(request.token);
			return;
		}
		if (worker.getQueue().size() >= 16) { probes.remove(request.token); return; }
		if (probes.get(request.token) != request) return;
		worker.schedule(() -> probe(request), Math.min(2000, 120000 - (now - request.started)), TimeUnit.MILLISECONDS);
	}

	/** Request-local numeric IDs correlate candidates without exposing paths. Log only state changes. */
	private static void candidateLog(Request request, ImageEventIndex.Path path, String state) {
		if (!BuildConfig.DEBUG) return;
		Integer id = request.candidateIds.get(path.value);
		if (id == null) {
			if (request.candidateIds.size() >= 64) return;
			id = request.candidateIds.size() + 1;
			request.candidateIds.put(path.value, id);
		}
		String detail = "quality=" + path.quality + " " + state;
		if (detail.equals(request.candidateStates.put(id, detail))) return;
		log("candidate", "request=" + request.token + " candidate=" + id + " " + detail
				+ " elapsedMs=" + (SystemClock.elapsedRealtime() - request.started));
	}

	private void retryOrFinish(Context context, NotificationManager manager, String tag, int id, Request request, String reason) {
		if (!retry(context, manager, tag, id, request, reason)) finish(request, reason);
	}

	private boolean retry(Context context, NotificationManager manager, String tag, int id, Request request, String reason) {
		long elapsed = SystemClock.elapsedRealtime() - request.started;
		long remaining = request.deadline - SystemClock.elapsedRealtime();
		if (remaining <= 0 || pending.get(request.key) != request) return false;
		request.attempts++;
		if (request.attempts == 1) log("retry", "request=" + request.token + " reason=" + reason);
		long delay = Math.min(remaining, elapsed < 1000 ? 100 : 500);
		try {
			request.future = worker.schedule(() -> resolve(context, manager, tag, id, request), delay, TimeUnit.MILLISECONDS);
			return true;
		} catch (RejectedExecutionException overloaded) {
			finish(request, "queue_full");
			return true;
		}
	}

	private void finish(Request request, String reason) {
		pending.remove(request.key, request);
		wxgfCache.close(request.cacheOwner);
		largePreview.cancel(request.token);
		log("fallback", "request=" + request.token + " reason=" + reason + " scans=0");
	}

	private static BitmapFactory.Options bounds(File file) {
		BitmapFactory.Options info = new BitmapFactory.Options();
		info.inJustDecodeBounds = true;
		BitmapFactory.decodeFile(file.getAbsolutePath(), info);
		return info;
	}

	private static BitmapFactory.Options bounds(byte[] bytes) {
		BitmapFactory.Options info = new BitmapFactory.Options();
		info.inJustDecodeBounds = true;
		BitmapFactory.decodeByteArray(bytes, 0, bytes.length, info);
		return info;
	}

	static Bitmap decode(Candidate candidate) {
		ImagePreviewPolicy.Size output = ImagePreviewPolicy.decodeSize(candidate.width, candidate.height);
		int sample = ImagePreviewPolicy.sampleSize(candidate.width, candidate.height, output.width, output.height);
		BitmapFactory.Options options = new BitmapFactory.Options();
		options.inSampleSize = sample;
		options.inScaled = false;
		options.inPreferredConfig = Bitmap.Config.ARGB_8888;
		Bitmap decoded = candidate.decodedBytes == null
				? BitmapFactory.decodeFile(candidate.file.getAbsolutePath(), options)
				: BitmapFactory.decodeByteArray(candidate.decodedBytes, 0, candidate.decodedBytes.length, options);
		if (decoded == null) return null;
		if (candidate.file.length() != candidate.size || candidate.file.lastModified() != candidate.modified) {
			decoded.recycle();
			return null;
		}
		ImagePreviewPolicy.Size exact = ImagePreviewPolicy.decodeSize(decoded.getWidth(), decoded.getHeight());
		if (exact.width == decoded.getWidth() && exact.height == decoded.getHeight()) return decoded;
		Bitmap scaled = Bitmap.createScaledBitmap(decoded, exact.width, exact.height, true);
		if (scaled != decoded) decoded.recycle();
		return scaled;
	}

	private static ImagePreviewPolicy.Size targetSize(Context context) {
		Resources resources = context.getResources();
		DisplayMetrics display = resources.getDisplayMetrics();
		int width = systemDimension(resources, "notification_big_picture_max_width");
		int height = systemDimension(resources, "notification_big_picture_max_height");
		if (width <= 0) width = display.widthPixels;
		if (height <= 0) height = Math.max(1, display.heightPixels / 2);
		return ImagePreviewPolicy.fitInside(width, height, width, height, ImagePreviewPolicy.MAX_DISPLAY_PIXELS);
	}

	@SuppressLint("DiscouragedApi") // Framework notification dimensions are private resources and vary by device density.
	private static int systemDimension(Resources resources, String name) {
		int id = resources.getIdentifier(name, "dimen", "android");
		if (id == 0) return 0;
		try { return resources.getDimensionPixelSize(id); }
		catch (Resources.NotFoundException unavailable) { return 0; }
	}

	private void publish(Context context, NotificationManager manager, String tag, int id, Request request, Bitmap bitmap) {
		try {
			Notification current = null;
			boolean notificationExists = false;
			long activeToken = 0;
			for (StatusBarNotification active : manager.getActiveNotifications()) {
				if (active.getId() != id || !Objects.equals(active.getTag(), tag)) continue;
				notificationExists = true;
				Notification candidate = active.getNotification();
				activeToken = candidate.extras.getLong(TOKEN);
				if (ImageCandidateSelector.matchesRequest(request.token, activeToken)) current = candidate;
				break;
			}
			if (current == null || pending.get(request.key) != request) {
				bitmap.recycle();
				log("discarded", "request=" + request.token + " reason=notification_removed_or_replaced"
						+ " notificationExists=" + notificationExists + " activeToken=" + activeToken
						+ " pendingMatches=" + (pending.get(request.key) == request));
				return;
			}
			Notification result = buildPreviewNotification(context, XposedBridge.getModuleApplicationInfo(), current, bitmap, request.token,
					request.identity == null ? 0 : request.identity.serverId);
			manager.notify(tag, id, result);
			log("published", "request=" + request.token + " style=FitStart actions="
					+ (result.actions == null ? 0 : result.actions.length) + " picture=" + pictureSize(result));
			previews.put(request.key, new Preview(request, bitmap, SystemClock.elapsedRealtime()));
			prunePreviews(SystemClock.elapsedRealtime());
			main.postDelayed(() -> prunePreviews(SystemClock.elapsedRealtime()), PREVIEW_KEEP_MS);
		} catch (Exception failure) {
			log("publish_failed", "request=" + request.token + " type=" + failure.getClass().getSimpleName());
		} finally {
			pending.remove(request.key, request);
			wxgfCache.close(request.cacheOwner);
			largePreview.cancel(request.token);
		}
	}

	private static String pictureSize(Notification notification) {
		Bitmap picture = notification.extras.getParcelable(Notification.EXTRA_PICTURE);
		return picture == null ? "none" : picture.getWidth() + "x" + picture.getHeight();
	}

	static Notification buildPreviewNotification(Context context, ApplicationInfo moduleInfo, Notification current, Bitmap bitmap, long token) {
		ImageNotificationIdentity identity = notificationIdentity(current);
		return buildPreviewNotification(context, moduleInfo, current, bitmap, token, identity == null ? 0 : identity.serverId);
	}

	static Notification buildPreviewNotification(Context context, ApplicationInfo moduleInfo, Notification current, Bitmap bitmap,
			long token, long imageServerId) {
		Notification.Builder builder = Notification.Builder.recoverBuilder(context, current);
		if (WeChatNotificationAppearance.isMessaging(current)) {
			// The expanded renderer appends the image to the native messaging layout.
			builder.setCustomBigContentView(null);
		} else {
			// The notification belongs to WeChat, but these layout resources belong to the installed module.
			RemoteViews expanded = ImagePreviewRemoteViews.create(moduleInfo, R.layout.wechat_image_preview);
			expanded.setTextViewText(R.id.wechat_preview_title, current.extras.getCharSequence(Notification.EXTRA_TITLE));
			expanded.setImageViewBitmap(R.id.wechat_preview_image, bitmap);
			builder.setStyle(new Notification.DecoratedCustomViewStyle()).setCustomBigContentView(expanded);
		}
		Notification result = builder.setOnlyAlertOnce(true).build();
		NotificationMessages.copyIdentityExtras(current, result);
		result.extras.remove(Notification.EXTRA_PICTURE_ICON); // Do not retain an offloaded icon from an older preview.
		result.extras.putParcelable(Notification.EXTRA_PICTURE, bitmap);
		result.extras.putBoolean(READY, true);
		result.extras.putLong(IMAGE_MESSAGE_ID, imageServerId);
		result.extras.putLong(TOKEN, token);
		// recoverBuilder() already parceled the actions, so the notify hook may skip its own rebuild.
		NevoDecoratorService.LocalDecorator.markActionsSerialized(result);
		return result;
	}

	private void reattach(Context context, NotificationManager manager, String tag, int id, Preview preview) {
		Notification current = active(manager, tag, id);
		if (current == null || isPreview(current) || current.extras.getLong(TOKEN) != preview.request.token
				|| previews.get(id + ":" + tag) != preview
				|| SystemClock.elapsedRealtime() - preview.publishedAt >= PREVIEW_KEEP_MS) return;
		try {
			Notification result = buildPreviewNotification(context, XposedBridge.getModuleApplicationInfo(), current, preview.bitmap,
					preview.request.token, preview.request.identity == null ? 0 : preview.request.identity.serverId);
			manager.notify(tag, id, result);
			log("reattached", "request=" + preview.request.token + " id=" + id + " style=FitStart");
		} catch (Exception failure) {
			log("reattach_failed", "request=" + preview.request.token + " type=" + failure.getClass().getSimpleName());
		}
	}

	private synchronized void prunePreviews(long now) {
		for (Map.Entry<String, Preview> entry : previews.entrySet())
			if (now - entry.getValue().publishedAt >= PREVIEW_KEEP_MS) previews.remove(entry.getKey(), entry.getValue());
		long bytes = 0;
		for (Preview preview : previews.values()) bytes += preview.bytes;
		while (previews.size() > PREVIEW_CACHE || bytes > PREVIEW_CACHE_BYTES) {
			String oldest = null;
			long oldestTime = Long.MAX_VALUE;
			for (Map.Entry<String, Preview> entry : previews.entrySet())
				if (entry.getValue().publishedAt < oldestTime) { oldestTime = entry.getValue().publishedAt; oldest = entry.getKey(); }
			if (oldest == null) return;
			Preview removed = previews.remove(oldest);
			if (removed != null) bytes -= removed.bytes;
		}
	}

	static final class Candidate {
		final File file;
		final long size, modified;
		final int width, height;
		final int quality;
		final String mime;
		final byte[] decodedBytes;
		Candidate(File file, long size, long modified, int width, int height, String mime, int quality,
				byte[] decodedBytes) {
			this.file = file; this.size = size; this.modified = modified;
			this.width = width; this.height = height; this.mime = mime; this.quality = quality;
			this.decodedBytes = decodedBytes;
		}
	}

	/** One converted candidate across all requests; JNI work always runs outside this lock. */
	static final class CandidateCache {
		static final class Owner { private boolean closed; }
		private Owner owner;
		private Candidate candidate;

		synchronized Candidate get(Owner request, File file, long size, long modified) {
			if (request.closed || owner != request || candidate == null || !candidate.file.equals(file)) return null;
			if (candidate.size == size && candidate.modified == modified) return candidate;
			candidate = null;
			owner = null;
			return null;
		}

		synchronized void retain(Owner request, Candidate best) {
			if (request.closed) return;
			if (best != null && best.decodedBytes != null && best.decodedBytes.length > 0
					&& best.decodedBytes.length <= MAX_SOURCE_BYTES && best.size > 0 && best.size <= MAX_SOURCE_BYTES
					&& best.file.length() == best.size && best.file.lastModified() == best.modified) {
				owner = request;
				candidate = best;
			} else if (owner == request) {
				owner = null;
				candidate = null;
			}
		}

		synchronized void close(Owner request) {
			request.closed = true;
			if (owner == request) {
				owner = null;
				candidate = null;
			}
		}
	}

	private static final class Scan {
		Candidate best;
		int valid;
		Scan(Candidate best) { this.best = best; }
	}

	private static final class Preview {
		final Request request;
		final long publishedAt;
		final int bytes;
		final Bitmap bitmap;
		Preview(Request request, Bitmap bitmap, long publishedAt) {
			this.request = request;
			this.bitmap = bitmap;
			this.publishedAt = publishedAt;
			bytes = bitmap.getAllocationByteCount();
		}
	}

	private static final class Request {
		final CandidateCache.Owner cacheOwner = new CandidateCache.Owner();
		final ReattachRetries reattachRetries = new ReattachRetries();
		final ImageNotificationIdentity identity;
		final List<String> messages;
		volatile String eventKey;
		List<ImageEventIndex.Path> probePaths;
		boolean probeStarted;
		final Map<String, String> probeStates = new LinkedHashMap<>();
		final Map<String, Integer> candidateIds = new LinkedHashMap<>();
		final Map<Integer, String> candidateStates = new LinkedHashMap<>();
		final String key;
		private final TalkerSource talkerSource;
		final long token = SEQUENCE.incrementAndGet(), received = System.currentTimeMillis();
		final long when, started = SystemClock.elapsedRealtime();
		final long notificationToken;
		final int waitMillis;
		long deadline;
		int attempts;
		boolean diagnosed, pathFailureLogged;
		boolean largeLookupLogged, largeSubmitAttempted, largeDownloadComplete, publishing;
		long largeNextLookupAt;
		WeChatImageDownloader.BaseRow largeRow;
		volatile List<ImageEventIndex.Path> largePaths;
		volatile String resolvedTalker;
		volatile ScheduledFuture<?> future;
		final CharSequence title, text;
		Request(String key, TalkerSource talkerSource, Notification n, List<String> messages, int waitMillis,
				ImageNotificationIdentity identity) {
			this.identity = identity;
			this.waitMillis = waitMillis;
			deadline = started + waitMillis;
			this.messages = messages;
			this.key = key;
			this.talkerSource = talkerSource;
			when = n.when;
			notificationToken = n.extras.getLong(WeChatNotificationRemoval.NOTIFICATION_ROUND_TOKEN);
			title = n.extras.getCharSequence(Notification.EXTRA_TITLE);
			text = n.extras.getCharSequence(Notification.EXTRA_TEXT);
		}
		String talker() { return talkerSource == null ? null : talkerSource.talker(); }
	}
}
