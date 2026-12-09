package com.termux.view;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalOutput;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;

@RunWith(AndroidJUnit4.class)
public class EmojiRendererInstrumentedTest {

    private static final class TestOutput extends TerminalOutput {
        @Override public void write(byte[] data, int offset, int count) { }
        @Override public void titleChanged(String oldTitle, String newTitle) { }
        @Override public void onCopyTextToClipboard(String text) { }
        @Override public void onPasteTextFromClipboard() { }
        @Override public void onBell() { }
        @Override public void onColorsChanged() { }
    }

    @Test
    public void statsEmojiRenderWithBundledAssets() throws Exception {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Context context = instrumentation.getTargetContext();
        instrumentation.runOnMainSync(() -> {
            try {
                renderStatsEmoji(context);
            } catch (Exception exception) {
                throw new RuntimeException(exception);
            }
        });
    }

    private static void renderStatsEmoji(Context context) throws Exception {
        TerminalView terminalView = new TerminalView(context, null);
        terminalView.setTextSize(32);
        assertNotNull(terminalView.mRenderer);
        assertNotNull(terminalView.mRenderer.mEmojiTypeface);

        TerminalEmulator emulator = new TerminalEmulator(new TestOutput(), 64, 3, 20, 40, null, null);
        String text = "🕸️ 192.168.192.5\r\n🇨🇭 84.17.53.155 🪐cafe04eba9\r\n";
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        emulator.append(bytes, bytes.length);

        Bitmap image = Bitmap.createBitmap(1400, 180, Bitmap.Config.ARGB_8888);
        terminalView.mRenderer.render(emulator, new Canvas(image), 0, -1, -1, -1, -1);

        String renderedText = emulator.getScreen().getSelectedText(0, 0, 64, 2);
        assertTrue("terminal buffer should retain the ringed-planet code point", renderedText.contains("\uD83E\uDE90"));
        Field bitmapField = TerminalRenderer.class.getDeclaredField("mRingedPlanetBitmap");
        bitmapField.setAccessible(true);
        assertNotNull("renderer should load the bundled ringed-planet bitmap", bitmapField.get(terminalView.mRenderer));

        assertTrue("ringed planet bitmap should draw colored pixels",
            countColoredPixels(image, terminalView.mRenderer, 16, 18, 1) > 0);
        assertTrue("spider-web emoji should render",
            countNonTransparentPixels(image, terminalView.mRenderer, 0, 2, 0) > 0);
        assertTrue("Swiss country flag should render as a colored emoji",
            countColoredPixels(image, terminalView.mRenderer, 0, 2, 1) > 0);
    }

    private static int countColoredPixels(Bitmap image, TerminalRenderer renderer,
                                          int startColumn, int endColumn, int row) {
        int count = 0;
        int left = Math.max(0, (int) (renderer.mFontWidth * startColumn));
        int right = Math.min(image.getWidth(), (int) (renderer.mFontWidth * endColumn));
        int top = renderer.mFontLineSpacingAndAscent + row * renderer.mFontLineSpacing;
        int bottom = Math.min(image.getHeight(), top + renderer.mFontLineSpacing);
        for (int y = Math.max(0, top); y < bottom; y++) {
            for (int x = left; x < right; x++) {
                int pixel = image.getPixel(x, y);
                if (Color.alpha(pixel) != 0 &&
                    (Color.red(pixel) != Color.green(pixel) || Color.green(pixel) != Color.blue(pixel))) {
                    count++;
                }
            }
        }
        return count;
    }

    private static int countNonTransparentPixels(Bitmap image, TerminalRenderer renderer,
                                                 int startColumn, int endColumn, int row) {
        int count = 0;
        int left = Math.max(0, (int) (renderer.mFontWidth * startColumn));
        int right = Math.min(image.getWidth(), (int) (renderer.mFontWidth * endColumn));
        int top = renderer.mFontLineSpacingAndAscent + row * renderer.mFontLineSpacing;
        int bottom = Math.min(image.getHeight(), top + renderer.mFontLineSpacing);
        for (int y = Math.max(0, top); y < bottom; y++) {
            for (int x = left; x < right; x++) {
                if (Color.alpha(image.getPixel(x, y)) != 0) count++;
            }
        }
        return count;
    }
}
