package com.oasisfeng.nevo.decorators.wechat;

import android.graphics.Bitmap;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {26, 28}, manifest = Config.NONE)
public class ImagePreviewDecodeTest {
	private static final byte[] PNG_SIGNATURE = {
			(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'
	};

	@Rule public TemporaryFolder files = new TemporaryFolder();

	@Test public void longImageIsNotShrunkToNotificationHeight() throws Exception {
		assertDecodedSize(1080, 6000, false, 848, 4714);
	}

	@Test public void convertedImageBytesUseTheSameResolutionPolicy() throws Exception {
		assertDecodedSize(3000, 3000, true, 1200, 1200);
	}

	@Test public void smallImageIsNotUpscaled() throws Exception {
		assertDecodedSize(320, 240, false, 320, 240);
	}

	private void assertDecodedSize(int width, int height, boolean converted, int outputWidth, int outputHeight)
			throws Exception {
		File file = files.newFile("synthetic-image.png");
		byte[] png = syntheticPng(width, height);
		byte[] bytes = null;
		if (converted) {
			bytes = png;
			// The original file only supplies the identity/stability check after native conversion.
			try (FileOutputStream output = new FileOutputStream(file)) { output.write(1); }
		} else {
			try (FileOutputStream output = new FileOutputStream(file)) { output.write(png); }
		}
		ImagePreviewLoader.Candidate candidate = new ImagePreviewLoader.Candidate(file, file.length(),
				file.lastModified(), width, height, "image/png", ImagePreviewPolicy.QUALITY_HD, bytes);
		Bitmap decoded = ImagePreviewLoader.decode(candidate);
		assertNotNull(decoded);
		try {
			assertEquals(outputWidth, decoded.getWidth());
			assertEquals(outputHeight, decoded.getHeight());
			assertTrue((long) decoded.getWidth() * decoded.getHeight() <= ImagePreviewPolicy.MAX_PIXELS);
		} finally { decoded.recycle(); }
	}

	/** Builds a valid 1-bit grayscale PNG directly to avoid slow multi-megapixel ARGB encoding in Robolectric. */
	private static byte[] syntheticPng(int width, int height) throws IOException {
		ByteArrayOutputStream png = new ByteArrayOutputStream();
		png.write(PNG_SIGNATURE);

		ByteArrayOutputStream ihdr = new ByteArrayOutputStream(13);
		try (DataOutputStream data = new DataOutputStream(ihdr)) {
			data.writeInt(width);
			data.writeInt(height);
			data.writeByte(1); // bit depth: 1-bit
			data.writeByte(0); // color type: grayscale
			data.writeByte(0); // compression method: deflate
			data.writeByte(0); // filter method: adaptive
			data.writeByte(0); // interlace method: none
		}
		writeChunk(png, "IHDR", ihdr.toByteArray());

		ByteArrayOutputStream idat = new ByteArrayOutputStream();
		Deflater deflater = new Deflater(Deflater.BEST_SPEED);
		try (DeflaterOutputStream compressed = new DeflaterOutputStream(idat, deflater)) {
			byte[] row = new byte[1 + (width + 7) / 8]; // filter byte 0 (None) + zeroed 1-bit pixels
			for (int y = 0; y < height; y++) compressed.write(row);
		} finally { deflater.end(); }
		writeChunk(png, "IDAT", idat.toByteArray());

		writeChunk(png, "IEND", new byte[0]);
		return png.toByteArray();
	}

	private static void writeChunk(ByteArrayOutputStream png, String type, byte[] data) throws IOException {
		byte[] typeBytes = type.getBytes(StandardCharsets.US_ASCII);
		CRC32 crc = new CRC32();
		crc.update(typeBytes);
		crc.update(data);
		DataOutputStream out = new DataOutputStream(png);
		out.writeInt(data.length);
		out.write(typeBytes);
		out.write(data);
		out.writeInt((int) crc.getValue());
	}
}
