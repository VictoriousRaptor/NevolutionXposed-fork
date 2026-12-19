package com.oasisfeng.nevo.xposed;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.widget.Toast;

import androidx.preference.EditTextPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceManager;
import com.oasisfeng.nevo.decorators.wechat.ClawBotQuickReplyPolicy;
import com.oasisfeng.nevo.decorators.wechat.ImagePreviewPolicy;

import java.util.List;
import java.util.Objects;

import static com.oasisfeng.nevo.xposed.RemotePreferenceStore.KEY_ENABLED;
import static com.oasisfeng.nevo.xposed.RemotePreferenceStore.KEY_QUICK_REPLY;
import static com.oasisfeng.nevo.xposed.RemotePreferenceStore.KEY_QUICK_REPLY_CLAWBOT;
import static com.oasisfeng.nevo.xposed.RemotePreferenceStore.KEY_QUICK_REPLY_CLAWBOT_KEYWORDS;
import static com.oasisfeng.nevo.xposed.RemotePreferenceStore.KEY_QUICK_REPLY_SEMANTIC;
import static com.oasisfeng.nevo.xposed.RemotePreferenceStore.KEY_QUICK_REPLY_SEMANTIC_DIRECT_SEND;


public class MainPreference extends PreferenceFragmentCompat {
	private final SharedPreferences.OnSharedPreferenceChangeListener preferenceListener = (preferences, key) -> {
		if (KEY_ENABLED.equals(key) || KEY_QUICK_REPLY.equals(key) || KEY_QUICK_REPLY_SEMANTIC.equals(key)
				|| KEY_QUICK_REPLY_CLAWBOT.equals(key)) updateDirectSendPreference(preferences);
		if (KEY_QUICK_REPLY_CLAWBOT_KEYWORDS.equals(key)) updateKeywordPreference(preferences);
	};

	@Override public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
		final PreferenceManager manager = getPreferenceManager();
		manager.setStorageDeviceProtected();
		setPreferencesFromResource(R.xml.main_preference, rootKey);
		updateDirectSendPreference(manager.getSharedPreferences());
		EditTextPreference keywords = findPreference(KEY_QUICK_REPLY_CLAWBOT_KEYWORDS);
		if (keywords != null) {
			keywords.setOnBindEditTextListener(editor -> {
				editor.setSingleLine(false);
				editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
				editor.setMinLines(3);
				editor.setGravity(Gravity.TOP | Gravity.START);
				editor.setHint(R.string.decorator_wechat_quick_reply_clawbot_keywords_hint);
				if (keywords.getText() == null) {
					editor.setText(ClawBotQuickReplyPolicy.DEFAULT_KEYWORD);
					editor.setSelection(editor.length());
				}
			});
			keywords.setSummaryProvider((Preference.SummaryProvider<EditTextPreference>) preference -> {
				List<String> active = ClawBotQuickReplyPolicy.parseKeywords(preference.getText());
				return active.isEmpty() ? getString(R.string.decorator_wechat_quick_reply_clawbot_keywords_cleared)
						: getString(R.string.decorator_wechat_quick_reply_clawbot_keywords_active, String.join("\n", active));
			});
		}
		EditTextPreference wait = findPreference(ImagePreviewPolicy.PREF_WAIT_MS);
		if (wait == null) return;
		wait.setOnBindEditTextListener(editor -> editor.setInputType(InputType.TYPE_CLASS_NUMBER));
		wait.setSummaryProvider((Preference.SummaryProvider<EditTextPreference>) preference -> getString(R.string.decorator_wechat_image_wait_summary,
				ImagePreviewPolicy.waitMillis(preference.getText())));
		wait.setOnPreferenceChangeListener((preference, value) -> {
			if (value instanceof String && ImagePreviewPolicy.isValidWaitMillis((String) value)) return true;
			Toast.makeText(requireContext(), getString(R.string.decorator_wechat_image_wait_range,
					ImagePreviewPolicy.MIN_WAIT_MS, ImagePreviewPolicy.MAX_WAIT_MS), Toast.LENGTH_SHORT).show();
			return false;
		});
	}

	@Override public void onStart() {
		super.onStart();
		SharedPreferences preferences = getPreferenceManager().getSharedPreferences();
		preferences.registerOnSharedPreferenceChangeListener(preferenceListener);
		updateDirectSendPreference(preferences);
		updateKeywordPreference(preferences);
	}

	@Override public void onStop() {
		getPreferenceManager().getSharedPreferences().unregisterOnSharedPreferenceChangeListener(preferenceListener);
		super.onStop();
	}

	private void updateKeywordPreference(SharedPreferences preferences) {
		EditTextPreference keywords = findPreference(KEY_QUICK_REPLY_CLAWBOT_KEYWORDS);
		if (keywords == null) return;
		String stored = ClawBotQuickReplyPolicy.readKeywords(preferences);
		if (!Objects.equals(stored, keywords.getText())) keywords.setText(stored);
	}

	private void updateDirectSendPreference(SharedPreferences preferences) {
		Preference directSend = findPreference(KEY_QUICK_REPLY_SEMANTIC_DIRECT_SEND);
		if (directSend != null) directSend.setEnabled(isDirectSendEnabled(preferences));
	}

	static boolean isDirectSendEnabled(SharedPreferences preferences) {
		return RemotePreferenceStore.readBoolean(preferences, KEY_ENABLED)
				&& RemotePreferenceStore.readBoolean(preferences, KEY_QUICK_REPLY)
				&& (RemotePreferenceStore.readBoolean(preferences, KEY_QUICK_REPLY_SEMANTIC)
						|| RemotePreferenceStore.readBoolean(preferences, KEY_QUICK_REPLY_CLAWBOT));
	}
}
