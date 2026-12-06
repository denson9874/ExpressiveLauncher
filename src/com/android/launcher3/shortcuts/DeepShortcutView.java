/*
 * Copyright (C) 2016 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.launcher3.shortcuts;

import android.content.Context;
import android.content.pm.ShortcutInfo;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.View;
import android.widget.FrameLayout;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.core.graphics.ColorUtils;

import com.android.launcher3.BubbleTextView;
import com.android.launcher3.Launcher;
import com.android.launcher3.LauncherAppState;
import com.android.launcher3.R;
import com.android.launcher3.Utilities;
import com.android.launcher3.icons.BitmapInfo;
import com.android.launcher3.icons.CacheableShortcutInfo;
import com.android.launcher3.icons.mono.ThemedIconDrawable;
import com.android.launcher3.model.data.WorkspaceItemInfo;
import com.android.launcher3.popup.PopupContainerWithArrow;
import com.android.launcher3.views.BubbleTextHolder;

import app.lawnchair.theme.PureBlackTheme;
import app.lawnchair.theme.color.tokens.ColorTokens;
import app.lawnchair.util.DrawableUtilsKt;

/**
 * A {@link android.widget.FrameLayout} that contains an icon and a {@link BubbleTextView} for text.
 * This lets us animate the child BubbleTextView's background (transparent ripple) separately from
 * the {@link DeepShortcutView} background color.
 */
public class DeepShortcutView extends FrameLayout implements BubbleTextHolder {

    private static final Point sTempPoint = new Point();

    private final Drawable mTransparentDrawable = new ColorDrawable(Color.TRANSPARENT);

    private BubbleTextView mBubbleText;
    private View mIconView;

    private WorkspaceItemInfo mInfo;
    private ShortcutInfo mDetail;

    public DeepShortcutView(Context context) {
        this(context, null, 0);
    }

    public DeepShortcutView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public DeepShortcutView(Context context, AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        mBubbleText = findViewById(R.id.bubble_text);
        mBubbleText.setHideBadge(true);
        mBubbleText.setTextColor(ColorTokens.TextColorPrimary.resolveColor(getContext()));
        mIconView = findViewById(R.id.icon);
        if (mIconView != null && mIconView.getBackground() != null) {
            mIconView.getBackground().mutate().setTint(
                    ColorTokens.PopupColorSecondary.resolveColor(getContext()));
        }
        tryUpdateTextBackground();
    }

    @Override
    public void setBackground(Drawable background) {
        super.setBackground(background);
        tryUpdateTextBackground();
    }

    @Override
    public void setBackgroundResource(int resid) {
        super.setBackgroundResource(resid);
        tryUpdateTextBackground();
    }

    /**
     * Updates the text background to match the shape of this background (when applicable).
     */
    private void tryUpdateTextBackground() {
        if (!(getBackground() instanceof GradientDrawable) || mBubbleText == null) {
            return;
        }
        GradientDrawable background = (GradientDrawable) getBackground();

        int color = ColorTokens.PopupColorTertiary.resolveColor(getContext());
        GradientDrawable backgroundMask = new GradientDrawable();
        backgroundMask.setColor(color);
        backgroundMask.setShape(GradientDrawable.RECTANGLE);
        if (DrawableUtilsKt.getCornerRadiiCompat(background) != null) {
            backgroundMask.setCornerRadii(background.getCornerRadii());
        } else {
            backgroundMask.setCornerRadius(background.getCornerRadius());
        }

        RippleDrawable drawable = new RippleDrawable(ColorStateList.valueOf(color),
                mTransparentDrawable, backgroundMask);
        mBubbleText.setBackground(drawable);
    }

    @Override
    public BubbleTextView getBubbleText() {
        return mBubbleText;
    }

    public void setWillDrawIcon(boolean willDraw) {
        mIconView.setVisibility(willDraw ? View.VISIBLE : View.INVISIBLE);
    }

    public boolean willDrawIcon() {
        return mIconView.getVisibility() == View.VISIBLE;
    }

    /**
     * Returns the position of the center of the icon relative to the container.
     */
    public Point getIconCenter() {
        sTempPoint.y = sTempPoint.x = getMeasuredHeight() / 2;
        if (Utilities.isRtl(getResources())) {
            sTempPoint.x = getMeasuredWidth() - sTempPoint.x;
        }
        return sTempPoint;
    }

    /** package private **/
    public void applyShortcutInfo(WorkspaceItemInfo info, ShortcutInfo detail,
            PopupContainerWithArrow container) {
        applyShortcutInfo(info, detail, container, null);
    }

    /** package private **/
    public void applyShortcutInfo(WorkspaceItemInfo info, ShortcutInfo detail,
            PopupContainerWithArrow container, @Nullable Drawable tonalIcon) {
        mInfo = info;
        mDetail = detail;
        mBubbleText.applyFromWorkspaceItem(info);
        mBubbleText.setTextColor(ColorTokens.TextColorPrimary.resolveColor(getContext()));
        Drawable resolvedIcon = tonalIcon;
        if (resolvedIcon == null && info.bitmap != null && info.bitmap.getThemedBitmap() != null) {
            resolvedIcon = info.newIcon(
                    getContext(),
                    BitmapInfo.FLAG_THEMED | BitmapInfo.FLAG_NO_BADGE);
        }
        if (resolvedIcon == null) {
            resolvedIcon = guardLowContrastShortcutIcon(getContext(), mBubbleText.getIcon());
        }
        mIconView.setBackground(resolvedIcon);

        // Use the long label as long as it exists and fits.
        CharSequence longLabel = mDetail.getLongLabel();
        int availableWidth = mBubbleText.getWidth() - mBubbleText.getTotalPaddingLeft()
                - mBubbleText.getTotalPaddingRight();
        boolean usingLongLabel = !TextUtils.isEmpty(longLabel)
                && mBubbleText.getPaint().measureText(longLabel.toString()) <= availableWidth;
        mBubbleText.setText(usingLongLabel ? longLabel : mDetail.getShortLabel());

        // TODO: Add the click handler to this view directly and not the child view.
        mBubbleText.setOnClickListener(container.getItemClickListener());
        mBubbleText.setOnLongClickListener(container.getItemDragHandler());
        mBubbleText.setOnTouchListener(container.getItemDragHandler());
    }

    /**
     * Builds an M3 Expressive tonal circle + monochrome glyph drawable when the shortcut's
     * {@link AdaptiveIconDrawable} provides a monochrome layer on Android 13+, or replaces
     * unthemed near-white ({@code #F0F0F0}–{@code #FFFFFF}) shortcut plates in Dark / Pure Black
     * popups with a neutral dark tonal circle ({@code #26262B}).
     */
    @Nullable
    public static Drawable tryBuildTonalShortcutIcon(Context context, ShortcutInfo detail) {
        if (detail == null) {
            return null;
        }
        int density = LauncherAppState.getIDP(context).fillResIconDpi;
        Drawable raw = CacheableShortcutInfo.getIcon(context, detail, density);
        if (raw == null) {
            return null;
        }
        if (Utilities.ATLEAST_T && raw instanceof AdaptiveIconDrawable adaptive) {
            Drawable mono = adaptive.getMonochrome();
            if (mono != null) {
                Drawable glyph = cloneDrawable(context, mono);
                int[] themedColors = ThemedIconDrawable.getColors(context);
                int bgColor = themedColors[0];
                int fgColor = themedColors[1];
                if (Color.alpha(bgColor) == 0) {
                    bgColor = ColorTokens.PopupColorSecondary.resolveColor(context);
                }
                GradientDrawable plate = new GradientDrawable();
                plate.setShape(GradientDrawable.OVAL);
                plate.setColor(bgColor);
                glyph.setTint(fgColor);
                LayerDrawable layered = new LayerDrawable(new Drawable[] { plate, glyph });
                int inset = Math.round(-2f * context.getResources().getDisplayMetrics().density);
                layered.setLayerInset(1, inset, inset, inset, inset);
                return layered;
            }
        }
        return tryReplateNearWhiteShortcutForDark(context, raw);
    }

    @VisibleForTesting
    public static final int PURE_BLACK_SHORTCUT_PLATE_COLOR = 0xFF26262B;

    private static Drawable cloneDrawable(Context context, Drawable src) {
        return (src.getConstantState() != null
                ? src.getConstantState().newDrawable(context.getResources())
                : src).mutate();
    }

    @ColorInt
    @VisibleForTesting
    public static int resolveDarkShortcutPlateColor(Context context) {
        if (PureBlackTheme.isEnabled(context)) {
            return PURE_BLACK_SHORTCUT_PLATE_COLOR;
        }
        int popupPrimary = ColorTokens.PopupColorPrimary.resolveColor(context);
        return ColorUtils.blendARGB(popupPrimary, Color.WHITE, 0.08f);
    }

    /**
     * Replaces unthemed solid near-white ({@code #F0F0F0}–{@code #FFFFFF}) shortcut background
     * plates (or transparent-background non-adaptive glyphs that LauncherIcons would wrap onto
     * {@code Color.WHITE}) with a neutral dark tonal circle in Dark / Pure Black mode.
     */
    @Nullable
    @VisibleForTesting
    public static Drawable tryReplateNearWhiteShortcutForDark(
            Context context, @Nullable Drawable raw) {
        if (raw == null || !Utilities.isDarkTheme(context)) {
            return null;
        }
        int plateColor = resolveDarkShortcutPlateColor(context);
        int textPrimary = ColorTokens.TextColorPrimary.resolveColor(context);
        int outSize = Math.max(
                96, Math.round(48f * context.getResources().getDisplayMetrics().density));

        if (raw instanceof AdaptiveIconDrawable adaptive) {
            if (!isNearWhiteAdaptivePlate(adaptive.getBackground())) {
                return null;
            }
            Drawable fgSource = adaptive.getForeground();
            if (fgSource == null) {
                return null;
            }
            Drawable fg = cloneDrawable(context, fgSource);
            if (shouldTintDarkAchromaticGlyph(fg, true)) {
                fg.setTint(textPrimary);
            }
            int extra = Math.round(outSize * AdaptiveIconDrawable.getExtraInsetFraction());
            return renderCircularShortcutIcon(
                    context, plateColor, fg, -extra, -extra, outSize + extra, outSize + extra,
                    outSize);
        }

        Bitmap sample = sampleDrawable(raw, 24, 0);
        try {
            if (hasTransparentCorners(sample)) {
                Drawable fg = cloneDrawable(context, raw);
                if (shouldTintDarkAchromaticGlyph(fg, false)) {
                    fg.setTint(textPrimary);
                }
                int inset = Math.round(outSize * 0.20f);
                return renderCircularShortcutIcon(
                        context, plateColor, fg, inset, inset, outSize - inset, outSize - inset,
                        outSize);
            }
            if (hasNearWhiteOuterRing(sample)) {
                Bitmap full = sampleDrawable(raw, outSize, 0);
                try {
                    replateNearWhitePixelsInPlace(full, plateColor, textPrimary);
                    return new BitmapDrawable(context.getResources(), clipBitmapToCircle(full));
                } finally {
                    full.recycle();
                }
            }
        } finally {
            sample.recycle();
        }
        return null;
    }

    private static Bitmap sampleDrawable(Drawable drawable, int size, int extraInset) {
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Rect saved = drawable.copyBounds();
        try {
            Canvas canvas = new Canvas(bmp);
            drawable.setBounds(-extraInset, -extraInset, size + extraInset, size + extraInset);
            drawable.draw(canvas);
        } finally {
            drawable.setBounds(saved);
        }
        return bmp;
    }

    private static boolean isNearWhiteAdaptivePlate(@Nullable Drawable bg) {
        if (bg == null) {
            return true;
        }
        Bitmap sample = sampleDrawable(bg, ICON_CONTRAST_SAMPLE_SIZE, 0);
        try {
            int opaque = 0;
            int nearWhite = 0;
            for (int y = 0; y < sample.getHeight(); y++) {
                for (int x = 0; x < sample.getWidth(); x++) {
                    int px = sample.getPixel(x, y);
                    if (Color.alpha(px) < 180) {
                        continue;
                    }
                    opaque++;
                    int r = Color.red(px);
                    int g = Color.green(px);
                    int b = Color.blue(px);
                    int chroma = Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
                    if (ColorUtils.calculateLuminance(px) >= 0.78 && chroma <= 32) {
                        nearWhite++;
                    }
                }
            }
            return opaque == 0 || (nearWhite / (float) opaque) >= 0.85f;
        } finally {
            sample.recycle();
        }
    }

    private static boolean shouldTintDarkAchromaticGlyph(Drawable fg, boolean adaptiveForeground) {
        int size = 24;
        int extra = adaptiveForeground
                ? Math.round(size * AdaptiveIconDrawable.getExtraInsetFraction())
                : 0;
        Bitmap sample = sampleDrawable(fg, size, extra);
        try {
            int opaque = 0;
            int colorful = 0;
            double lumSum = 0.0;
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    int px = sample.getPixel(x, y);
                    if (Color.alpha(px) < 128) {
                        continue;
                    }
                    opaque++;
                    int r = Color.red(px);
                    int g = Color.green(px);
                    int b = Color.blue(px);
                    int chroma = Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
                    if (chroma > 24) {
                        colorful++;
                    }
                    lumSum += ColorUtils.calculateLuminance(px);
                }
            }
            if (opaque == 0 || (colorful / (float) opaque) > 0.05f) {
                return false;
            }
            return (lumSum / opaque) < 0.65;
        } finally {
            sample.recycle();
        }
    }

    private static boolean hasTransparentCorners(Bitmap sample) {
        int w = sample.getWidth();
        int h = sample.getHeight();
        int transparentCorners = 0;
        int[][] corners = { {0, 0}, {w - 1, 0}, {0, h - 1}, {w - 1, h - 1} };
        for (int[] c : corners) {
            if (Color.alpha(sample.getPixel(c[0], c[1])) < 64) {
                transparentCorners++;
            }
        }
        int opaque = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (Color.alpha(sample.getPixel(x, y)) >= 128) {
                    opaque++;
                }
            }
        }
        return transparentCorners >= 3 && opaque > 0 && (opaque / (float) (w * h)) < 0.68f;
    }

    private static boolean hasNearWhiteOuterRing(Bitmap sample) {
        int w = sample.getWidth();
        int h = sample.getHeight();
        float cx = (w - 1) / 2f;
        float cy = (h - 1) / 2f;
        float radius = Math.min(w, h) / 2f;
        int ringOpaque = 0;
        int ringWhite = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                float distRatio = (float) Math.hypot(x - cx, y - cy) / radius;
                if (distRatio < 0.58f || distRatio > 0.88f) {
                    continue;
                }
                int px = sample.getPixel(x, y);
                if (Color.alpha(px) < 180) {
                    continue;
                }
                ringOpaque++;
                int r = Color.red(px);
                int g = Color.green(px);
                int b = Color.blue(px);
                int chroma = Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
                if (ColorUtils.calculateLuminance(px) >= 0.78 && chroma <= 32) {
                    ringWhite++;
                }
            }
        }
        return ringOpaque >= 8 && (ringWhite / (float) ringOpaque) >= 0.85f;
    }

    private static void replateNearWhitePixelsInPlace(
            Bitmap bmp, @ColorInt int plateColor, @ColorInt int textPrimary) {
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        int colorful = 0;
        int nonWhiteOpaque = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int px = bmp.getPixel(x, y);
                if (Color.alpha(px) < 128) continue;
                int r = Color.red(px);
                int g = Color.green(px);
                int b = Color.blue(px);
                int chroma = Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
                if (ColorUtils.calculateLuminance(px) < 0.78 || chroma > 32) {
                    nonWhiteOpaque++;
                    if (chroma > 24) colorful++;
                }
            }
        }
        boolean liftAchromaticGlyph = nonWhiteOpaque > 0
                && (colorful / (float) nonWhiteOpaque) <= 0.05f;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int px = bmp.getPixel(x, y);
                int a = Color.alpha(px);
                if (a == 0) continue;
                int r = Color.red(px);
                int g = Color.green(px);
                int b = Color.blue(px);
                int chroma = Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
                double lum = ColorUtils.calculateLuminance(px);
                if (chroma <= 32 && lum >= 0.72) {
                    float t = (float) Math.min(1.0, Math.max(0.0, (lum - 0.72) / 0.16));
                    int blended = ColorUtils.blendARGB(
                            liftAchromaticGlyph ? textPrimary : px, plateColor, t);
                    bmp.setPixel(x, y, ColorUtils.setAlphaComponent(blended, a));
                } else if (liftAchromaticGlyph && chroma <= 24) {
                    bmp.setPixel(x, y, ColorUtils.setAlphaComponent(textPrimary, a));
                }
            }
        }
    }

    private static Drawable renderCircularShortcutIcon(
            Context context, @ColorInt int plateColor, Drawable fg,
            int left, int top, int right, int bottom, int size) {
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Paint platePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        platePaint.setColor(plateColor);
        float r = size / 2f;
        canvas.drawCircle(r, r, r, platePaint);

        int save = canvas.save();
        Path clip = new Path();
        clip.addOval(new RectF(0f, 0f, size, size), Path.Direction.CW);
        canvas.clipPath(clip);
        Rect savedBounds = fg.copyBounds();
        try {
            fg.setBounds(left, top, right, bottom);
            fg.draw(canvas);
        } finally {
            fg.setBounds(savedBounds);
            canvas.restoreToCount(save);
        }
        return new BitmapDrawable(context.getResources(), out);
    }

    private static Bitmap clipBitmapToCircle(Bitmap src) {
        int size = src.getWidth();
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Paint shaderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        shaderPaint.setShader(
                new BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        float r = size / 2f;
        canvas.drawCircle(r, r, r, shaderPaint);
        return out;
    }

    private static final int ICON_CONTRAST_SAMPLE_SIZE = 16;

    @VisibleForTesting
    public static final int LOW_CONTRAST_NONE = 0;

    @VisibleForTesting
    public static final int LOW_CONTRAST_WHITE_GLYPH = 1;

    @VisibleForTesting
    public static final int LOW_CONTRAST_WHITE_SOLID = 2;

    /**
     * Classifies whether a sampled shortcut icon is effectively white-on-white or white-monochrome
     * so light popup surfaces can add a subtle tonal container backing without touching colorful icons.
     */
    @VisibleForTesting
    public static int classifyLowContrastIcon(@Nullable Bitmap bitmap) {
        if (bitmap == null || bitmap.getWidth() <= 0 || bitmap.getHeight() <= 0) {
            return LOW_CONTRAST_NONE;
        }
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        int totalPixels = width * height;
        int opaquePixels = 0;
        int nearWhitePixels = 0;
        int contrastingPixels = 0;

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int pixel = bitmap.getPixel(x, y);
                if (Color.alpha(pixel) < 128) {
                    continue;
                }
                opaquePixels++;
                int r = Color.red(pixel);
                int g = Color.green(pixel);
                int b = Color.blue(pixel);
                int maxChannel = Math.max(r, Math.max(g, b));
                int minChannel = Math.min(r, Math.min(g, b));
                int chroma = maxChannel - minChannel;
                double luminance = ColorUtils.calculateLuminance(pixel);
                if (luminance > 0.85 && chroma <= 28) {
                    nearWhitePixels++;
                }
                if (luminance < 0.72 || chroma > 28) {
                    contrastingPixels++;
                }
            }
        }
        if (opaquePixels == 0) {
            return LOW_CONTRAST_NONE;
        }
        float whiteRatio = nearWhitePixels / (float) opaquePixels;
        float contrastingRatio = contrastingPixels / (float) opaquePixels;
        if (whiteRatio < 0.90f || contrastingRatio >= 0.05f) {
            return LOW_CONTRAST_NONE;
        }
        float opaqueRatio = opaquePixels / (float) totalPixels;
        return opaqueRatio < 0.55f ? LOW_CONTRAST_WHITE_GLYPH : LOW_CONTRAST_WHITE_SOLID;
    }

    @Nullable
    @VisibleForTesting
    static Drawable guardLowContrastShortcutIcon(Context context, @Nullable Drawable icon) {
        if (icon == null) {
            return null;
        }
        @ColorInt int popupBg = ColorTokens.PopupColorPrimary.resolveColor(context);
        if (ColorUtils.calculateLuminance(popupBg) <= 0.5) {
            return icon;
        }
        Bitmap sample = Bitmap.createBitmap(
                ICON_CONTRAST_SAMPLE_SIZE,
                ICON_CONTRAST_SAMPLE_SIZE,
                Bitmap.Config.ARGB_8888);
        int classification;
        try {
            Rect savedBounds = icon.copyBounds();
            Canvas canvas = new Canvas(sample);
            icon.setBounds(0, 0, ICON_CONTRAST_SAMPLE_SIZE, ICON_CONTRAST_SAMPLE_SIZE);
            icon.draw(canvas);
            icon.setBounds(savedBounds);
            classification = classifyLowContrastIcon(sample);
        } finally {
            sample.recycle();
        }
        if (classification == LOW_CONTRAST_NONE) {
            return icon;
        }

        @ColorInt int onSurface = ColorTokens.TextColorPrimary.resolveColor(context);
        float density = context.getResources().getDisplayMetrics().density;
        GradientDrawable backing = new GradientDrawable();
        backing.setShape(GradientDrawable.OVAL);
        if (classification == LOW_CONTRAST_WHITE_GLYPH) {
            backing.setColor(ColorUtils.blendARGB(popupBg, onSurface, 0.72f));
            LayerDrawable layered = new LayerDrawable(new Drawable[] { backing, icon });
            int insetPx = Math.max(1, Math.round(3f * density));
            layered.setLayerInset(1, insetPx, insetPx, insetPx, insetPx);
            return layered;
        } else {
            backing.setColor(ColorUtils.setAlphaComponent(onSurface, 18));
            backing.setStroke(
                    Math.max(1, Math.round(1f * density)),
                    ColorUtils.setAlphaComponent(onSurface, 64));
            return new LayerDrawable(new Drawable[] { icon, backing });
        }
    }

    /**
     * Returns the shortcut info that is suitable to be added on the homescreen
     */
    public WorkspaceItemInfo getFinalInfo() {
        final WorkspaceItemInfo badged = new WorkspaceItemInfo(mInfo);
        // Queue an update task on the worker thread. This ensures that the badged
        // shortcut eventually gets its icon updated.
        Launcher.getLauncher(getContext()).getModel()
                .updateAndBindWorkspaceItem(badged, mDetail);
        return badged;
    }

    public View getIconView() {
        return mIconView;
    }

    public ShortcutInfo getDetail() {
        return mDetail;
    }
}
