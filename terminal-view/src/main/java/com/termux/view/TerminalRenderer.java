package com.termux.view;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.graphics.Typeface;

import com.termux.terminal.TerminalBuffer;
import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalRow;
import com.termux.terminal.TextStyle;
import com.termux.terminal.WcWidth;

/**
 * Renderer of a {@link TerminalEmulator} into a {@link Canvas}.
 * <p/>
 * Saves font metrics, so needs to be recreated each time the typeface or font size changes.
 */
public final class TerminalRenderer {

    /** Masks for U+1FB00..U+1FB3B, with bits representing sextant dots 1 through 6. */
    private static final int[] BLOCK_SEXTANT_MASKS = {
        0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F,
        0x10, 0x11, 0x12, 0x13, 0x14, 0x16, 0x17, 0x18, 0x19, 0x1A, 0x1B, 0x1C, 0x1D, 0x1E, 0x1F,
        0x20, 0x21, 0x22, 0x23, 0x24, 0x25, 0x26, 0x27, 0x28, 0x29, 0x2B, 0x2C, 0x2D, 0x2E, 0x2F,
        0x30, 0x31, 0x32, 0x33, 0x34, 0x35, 0x36, 0x37, 0x38, 0x39, 0x3A, 0x3B, 0x3C, 0x3D, 0x3E
    };

    final int mTextSize;
    final Typeface mTypeface;
    final Typeface mEmojiTypeface;
    private final Bitmap mRingedPlanetBitmap;
    private final Paint mTextPaint = new Paint();
    private final Paint mEmojiTextPaint = new Paint();
    private final RectF mRingedPlanetBounds = new RectF();

    /** The width of a single mono spaced character obtained by {@link Paint#measureText(String)} on a single 'X'. */
    final float mFontWidth;
    /** The {@link Paint#getFontSpacing()}. See http://www.fampennings.nl/maarten/android/08numgrid/font.png */
    final int mFontLineSpacing;
    /** The {@link Paint#ascent()}. See http://www.fampennings.nl/maarten/android/08numgrid/font.png */
    private final int mFontAscent;
    /** The {@link #mFontLineSpacing} + {@link #mFontAscent}. */
    final int mFontLineSpacingAndAscent;

    private final float[] asciiMeasures = new float[127];

    public TerminalRenderer(int textSize, Typeface typeface) {
        this(textSize, typeface, null, null);
    }

    public TerminalRenderer(int textSize, Typeface typeface, Typeface emojiTypeface) {
        this(textSize, typeface, emojiTypeface, null);
    }

    public TerminalRenderer(int textSize, Typeface typeface, Typeface emojiTypeface, Bitmap ringedPlanetBitmap) {
        mTextSize = textSize;
        mTypeface = typeface;
        mEmojiTypeface = emojiTypeface;
        mRingedPlanetBitmap = ringedPlanetBitmap;

        mTextPaint.setTypeface(typeface);
        mTextPaint.setAntiAlias(true);
        mTextPaint.setTextSize(textSize);

        mEmojiTextPaint.setTypeface(emojiTypeface == null ? typeface : emojiTypeface);
        mEmojiTextPaint.setAntiAlias(true);
        mEmojiTextPaint.setTextSize(textSize);

        mFontLineSpacing = (int) Math.ceil(mTextPaint.getFontSpacing());
        mFontAscent = (int) Math.ceil(mTextPaint.ascent());
        mFontLineSpacingAndAscent = mFontLineSpacing + mFontAscent;
        mFontWidth = mTextPaint.measureText("X");

        StringBuilder sb = new StringBuilder(" ");
        for (int i = 0; i < asciiMeasures.length; i++) {
            sb.setCharAt(0, (char) i);
            asciiMeasures[i] = mTextPaint.measureText(sb, 0, 1);
        }
    }

    /** Render the terminal to a canvas with at a specified row scroll, and an optional rectangular selection. */
    public final void render(TerminalEmulator mEmulator, Canvas canvas, int topRow,
                             int selectionY1, int selectionY2, int selectionX1, int selectionX2) {
        final boolean reverseVideo = mEmulator.isReverseVideo();
        final int endRow = topRow + mEmulator.mRows;
        final int columns = mEmulator.mColumns;
        final int cursorCol = mEmulator.getCursorCol();
        final int cursorRow = mEmulator.getCursorRow();
        final boolean cursorVisible = mEmulator.shouldCursorBeVisible();
        final TerminalBuffer screen = mEmulator.getScreen();
        final int[] palette = mEmulator.mColors.mCurrentColors;
        final int cursorShape = mEmulator.getCursorStyle();

        if (reverseVideo)
            canvas.drawColor(palette[TextStyle.COLOR_INDEX_FOREGROUND], PorterDuff.Mode.SRC);

        float heightOffset = mFontLineSpacingAndAscent;
        for (int row = topRow; row < endRow; row++) {
            heightOffset += mFontLineSpacing;

            final int cursorX = (row == cursorRow && cursorVisible) ? cursorCol : -1;
            int selx1 = -1, selx2 = -1;
            if (row >= selectionY1 && row <= selectionY2) {
                if (row == selectionY1) selx1 = selectionX1;
                selx2 = (row == selectionY2) ? selectionX2 : mEmulator.mColumns;
            }

            TerminalRow lineObject = screen.allocateFullLineIfNecessary(screen.externalToInternalRow(row));
            final char[] line = lineObject.mText;
            final int charsUsedInLine = lineObject.getSpaceUsed();

            long lastRunStyle = 0;
            boolean lastRunInsideCursor = false;
            boolean lastRunInsideSelection = false;
            int lastRunStartColumn = -1;
            int lastRunStartIndex = 0;
            boolean lastRunFontWidthMismatch = false;
            boolean lastRunIsBlockSextant = false;
            boolean lastRunUsesEmojiTypeface = false;
            int currentCharIndex = 0;
            float measuredWidthForRun = 0.f;

            for (int column = 0; column < columns; ) {
                final char charAtIndex = line[currentCharIndex];
                final boolean charIsHighsurrogate = Character.isHighSurrogate(charAtIndex);
                final int charsForCodePoint = charIsHighsurrogate ? 2 : 1;
                final int codePoint = charIsHighsurrogate ? Character.toCodePoint(charAtIndex, line[currentCharIndex + 1]) : charAtIndex;
                final int codePointWcWidth = WcWidth.width(codePoint);
                final boolean usesEmojiTypeface = isEmojiTypefaceCodePoint(codePoint);
                final boolean insideCursor = (cursorX == column || (codePointWcWidth == 2 && cursorX == column + 1));
                final boolean insideSelection = column >= selx1 && column <= selx2;
                final long style = lineObject.getStyle(column);

                final float regionalIndicatorPairHalfWidth = getRegionalIndicatorPairHalfWidth(
                    lineObject, line, charsUsedInLine, currentCharIndex, column, columns, codePoint, style);
                final float emojiVariationSelectorWidth = getEmojiVariationSelectorWidth(
                    line, charsUsedInLine, currentCharIndex, charsForCodePoint, codePoint);

                // Check if the measured text width for this code point is not the same as that expected by wcwidth().
                // This could happen for some fonts which are not truly monospace, or for more exotic characters such as
                // smileys which android font renders as wide.
                // If this is detected, we draw this code point scaled to match what wcwidth() expects.
                final float measuredCodePointWidth = !Float.isNaN(regionalIndicatorPairHalfWidth)
                    ? regionalIndicatorPairHalfWidth
                    : !Float.isNaN(emojiVariationSelectorWidth) ? emojiVariationSelectorWidth
                    : usesEmojiTypeface ? mEmojiTextPaint.measureText(line, currentCharIndex, charsForCodePoint)
                    : (codePoint < asciiMeasures.length) ? asciiMeasures[codePoint] : mTextPaint.measureText(line,
                        currentCharIndex, charsForCodePoint);
                final boolean fontWidthMismatch = Float.isNaN(regionalIndicatorPairHalfWidth) &&
                    Float.isNaN(emojiVariationSelectorWidth) && !usesEmojiTypeface &&
                    Math.abs(measuredCodePointWidth / mFontWidth - codePointWcWidth) > 0.01;
                final boolean isBlockSextant = isBlockSextant(codePoint);

                if (style != lastRunStyle || insideCursor != lastRunInsideCursor || insideSelection != lastRunInsideSelection ||
                    usesEmojiTypeface != lastRunUsesEmojiTypeface || fontWidthMismatch || lastRunFontWidthMismatch ||
                    isBlockSextant || lastRunIsBlockSextant) {
                    if (column == 0) {
                        // Skip first column as there is nothing to draw, just record the current style.
                    } else {
                        final int columnWidthSinceLastRun = column - lastRunStartColumn;
                        final int charsSinceLastRun = currentCharIndex - lastRunStartIndex;
                        int cursorColor = lastRunInsideCursor ? mEmulator.mColors.mCurrentColors[TextStyle.COLOR_INDEX_CURSOR] : 0;
                        boolean invertCursorTextColor = false;
                        if (lastRunInsideCursor && cursorShape == TerminalEmulator.TERMINAL_CURSOR_STYLE_BLOCK) {
                            invertCursorTextColor = true;
                        }
                        drawTextRun(canvas, line, palette, heightOffset, lastRunStartColumn, columnWidthSinceLastRun,
                            lastRunStartIndex, charsSinceLastRun, measuredWidthForRun,
                            cursorColor, cursorShape, lastRunStyle, reverseVideo || invertCursorTextColor || lastRunInsideSelection,
                            lastRunUsesEmojiTypeface);
                    }
                    measuredWidthForRun = 0.f;
                    lastRunStyle = style;
                    lastRunInsideCursor = insideCursor;
                    lastRunInsideSelection = insideSelection;
                    lastRunStartColumn = column;
                    lastRunStartIndex = currentCharIndex;
                    lastRunFontWidthMismatch = fontWidthMismatch;
                    lastRunIsBlockSextant = isBlockSextant;
                    lastRunUsesEmojiTypeface = usesEmojiTypeface;
                }
                measuredWidthForRun += measuredCodePointWidth;
                column += codePointWcWidth;
                currentCharIndex += charsForCodePoint;
                while (currentCharIndex < charsUsedInLine && WcWidth.width(line, currentCharIndex) <= 0) {
                    // Eat combining chars so that they are treated as part of the last non-combining code point,
                    // instead of e.g. being considered inside the cursor in the next run.
                    currentCharIndex += Character.isHighSurrogate(line[currentCharIndex]) ? 2 : 1;
                }
            }

            final int columnWidthSinceLastRun = columns - lastRunStartColumn;
            final int charsSinceLastRun = currentCharIndex - lastRunStartIndex;
            int cursorColor = lastRunInsideCursor ? mEmulator.mColors.mCurrentColors[TextStyle.COLOR_INDEX_CURSOR] : 0;
            boolean invertCursorTextColor = false;
            if (lastRunInsideCursor && cursorShape == TerminalEmulator.TERMINAL_CURSOR_STYLE_BLOCK) {
                invertCursorTextColor = true;
            }
            drawTextRun(canvas, line, palette, heightOffset, lastRunStartColumn, columnWidthSinceLastRun, lastRunStartIndex, charsSinceLastRun,
                measuredWidthForRun, cursorColor, cursorShape, lastRunStyle, reverseVideo || invertCursorTextColor || lastRunInsideSelection,
                lastRunUsesEmojiTypeface);
        }
    }

    /** Return half the shaped width of an adjacent, same-style regional-indicator pair. */
    private float getRegionalIndicatorPairHalfWidth(TerminalRow lineObject, char[] line, int charsUsedInLine,
                                                     int charIndex, int column, int columns, int codePoint, long style) {
        if (codePoint < 0x1F1E6 || codePoint > 0x1F1FF) return Float.NaN;

        int pairStart = -1;
        if (charIndex + 3 < charsUsedInLine) {
            int next = Character.toCodePoint(line[charIndex + 2], line[charIndex + 3]);
            if (next >= 0x1F1E6 && next <= 0x1F1FF && column + 1 < columns &&
                lineObject.getStyle(column + 1) == style) {
                pairStart = charIndex;
            }
        }
        if (pairStart < 0 && charIndex >= 2 && column > 0) {
            int previous = Character.toCodePoint(line[charIndex - 2], line[charIndex - 1]);
            if (previous >= 0x1F1E6 && previous <= 0x1F1FF && lineObject.getStyle(column - 1) == style)
                pairStart = charIndex - 2;
        }
        return pairStart < 0 ? Float.NaN : mTextPaint.measureText(line, pairStart, 4) / 2f;
    }

    private float getEmojiVariationSelectorWidth(char[] line, int charsUsedInLine, int charIndex,
                                                  int charsForCodePoint, int codePoint) {
        if (codePoint != 0x1F578 || charIndex + charsForCodePoint >= charsUsedInLine ||
            line[charIndex + charsForCodePoint] != 0xFE0F) return Float.NaN;
        return mEmojiTextPaint.measureText(line, charIndex, charsForCodePoint + 1);
    }

    private static boolean isEmojiTypefaceCodePoint(int codePoint) {
        return codePoint == 0x1F578 || codePoint == 0x1FA90;
    }

    private void drawTextRun(Canvas canvas, char[] text, int[] palette, float y, int startColumn, int runWidthColumns,
                             int startCharIndex, int runWidthChars, float mes, int cursor, int cursorStyle,
                             long textStyle, boolean reverseVideo, boolean useEmojiTypeface) {
        int foreColor = TextStyle.decodeForeColor(textStyle);
        final int effect = TextStyle.decodeEffect(textStyle);
        int backColor = TextStyle.decodeBackColor(textStyle);
        final boolean bold = (effect & (TextStyle.CHARACTER_ATTRIBUTE_BOLD | TextStyle.CHARACTER_ATTRIBUTE_BLINK)) != 0;
        final boolean underline = (effect & TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE) != 0;
        final boolean italic = (effect & TextStyle.CHARACTER_ATTRIBUTE_ITALIC) != 0;
        final boolean strikeThrough = (effect & TextStyle.CHARACTER_ATTRIBUTE_STRIKETHROUGH) != 0;
        final boolean dim = (effect & TextStyle.CHARACTER_ATTRIBUTE_DIM) != 0;

        if ((foreColor & 0xff000000) != 0xff000000) {
            // Let bold have bright colors if applicable (one of the first 8):
            if (bold && foreColor >= 0 && foreColor < 8) foreColor += 8;
            foreColor = palette[foreColor];
        }

        if ((backColor & 0xff000000) != 0xff000000) {
            backColor = palette[backColor];
        }

        // Reverse video here if _one and only one_ of the reverse flags are set:
        final boolean reverseVideoHere = reverseVideo ^ (effect & (TextStyle.CHARACTER_ATTRIBUTE_INVERSE)) != 0;
        if (reverseVideoHere) {
            int tmp = foreColor;
            foreColor = backColor;
            backColor = tmp;
        }

        float left = startColumn * mFontWidth;
        float right = left + runWidthColumns * mFontWidth;

        mes = mes / mFontWidth;
        boolean savedMatrix = false;
        if (Math.abs(mes - runWidthColumns) > 0.01) {
            canvas.save();
            canvas.scale(runWidthColumns / mes, 1.f);
            left *= mes / runWidthColumns;
            right *= mes / runWidthColumns;
            savedMatrix = true;
        }

        if (backColor != palette[TextStyle.COLOR_INDEX_BACKGROUND]) {
            // Only draw non-default background.
            mTextPaint.setColor(backColor);
            canvas.drawRect(left, y - mFontLineSpacingAndAscent + mFontAscent, right, y, mTextPaint);
        }

        if (cursor != 0) {
            mTextPaint.setColor(cursor);
            float cursorHeight = mFontLineSpacingAndAscent - mFontAscent;
            if (cursorStyle == TerminalEmulator.TERMINAL_CURSOR_STYLE_UNDERLINE) cursorHeight /= 4.;
            else if (cursorStyle == TerminalEmulator.TERMINAL_CURSOR_STYLE_BAR) right -= ((right - left) * 3) / 4.;
            canvas.drawRect(left, y - cursorHeight, right, y, mTextPaint);
        }

        final int codePoint = runWidthChars >= 2 && Character.isSurrogatePair(text[startCharIndex], text[startCharIndex + 1])
            ? Character.toCodePoint(text[startCharIndex], text[startCharIndex + 1]) : -1;
        if ((effect & TextStyle.CHARACTER_ATTRIBUTE_INVISIBLE) == 0) {
            if (dim) {
                int red = (0xFF & (foreColor >> 16));
                int green = (0xFF & (foreColor >> 8));
                int blue = (0xFF & foreColor);
                // Dim color handling used by libvte which in turn took it from xterm
                // (https://bug735245.bugzilla-attachments.gnome.org/attachment.cgi?id=284267):
                red = red * 2 / 3;
                green = green * 2 / 3;
                blue = blue * 2 / 3;
                foreColor = 0xFF000000 + (red << 16) + (green << 8) + blue;
            }

            mTextPaint.setFakeBoldText(bold);
            mTextPaint.setUnderlineText(underline);
            mTextPaint.setTextSkewX(italic ? -0.35f : 0.f);
            mTextPaint.setStrikeThruText(strikeThrough);
            mTextPaint.setColor(foreColor);
            mTextPaint.setTypeface(useEmojiTypeface && mEmojiTypeface != null ? mEmojiTypeface : mTypeface);

            if (isBlockSextant(codePoint)) {
                drawBlockSextant(canvas, left, y - mFontLineSpacing, right - left, foreColor, codePoint);
                if (underline || strikeThrough) {
                    float lineY = y - mFontLineSpacing / (strikeThrough ? 2f : 8f);
                    canvas.drawRect(left, lineY, right, lineY + Math.max(1, mTextSize / 14f), mTextPaint);
                }
            } else if (codePoint == 0x1FA90 && mRingedPlanetBitmap != null) {
                mRingedPlanetBounds.set(left, y - mFontLineSpacing, right, y);
                canvas.drawBitmap(mRingedPlanetBitmap, null, mRingedPlanetBounds, mTextPaint);
            } else {
                // The text alignment is the default Paint.Align.LEFT.
                canvas.drawTextRun(text, startCharIndex, runWidthChars, startCharIndex, runWidthChars, left, y - mFontLineSpacingAndAscent, false, mTextPaint);
            }
        }

        mTextPaint.setTypeface(mTypeface);

        if (savedMatrix) canvas.restore();
    }

    private static boolean isBlockSextant(int codePoint) {
        return codePoint >= 0x1FB00 && codePoint <= 0x1FB3B;
    }

    private void drawBlockSextant(Canvas canvas, float left, float top, float width, int color, int codePoint) {
        int mask = BLOCK_SEXTANT_MASKS[codePoint - 0x1FB00];
        float columnWidth = width / 2f;
        float rowHeight = mFontLineSpacing / 3f;
        mTextPaint.setAntiAlias(false);
        mTextPaint.setColor(color);
        for (int dot = 0; dot < 6; dot++) {
            if ((mask & (1 << dot)) == 0) continue;
            int column = dot % 2;
            int row = dot / 2;
            canvas.drawRect(left + column * columnWidth, top + row * rowHeight,
                left + (column + 1) * columnWidth, top + (row + 1) * rowHeight, mTextPaint);
        }
        mTextPaint.setAntiAlias(true);
    }

    public float getFontWidth() {
        return mFontWidth;
    }

    public int getFontLineSpacing() {
        return mFontLineSpacing;
    }
}
