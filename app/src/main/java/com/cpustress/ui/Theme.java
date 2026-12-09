package com.cpustress.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;

/**
 * 主题：支持「跟随系统」/「强制深色」/「强制浅色」三种模式。
 * 模式存在 "cpustress-ui" 里；界面重建（recreate）后用新调色板重绘。
 */
public final class Theme {

    public static final int MODE_SYSTEM = 0;
    public static final int MODE_DARK = 1;
    public static final int MODE_LIGHT = 2;

    private static final String PREFS = "cpustress-ui";

    public static int mode = MODE_SYSTEM;
    public static boolean dark = true;

    public static int background;
    public static int card;
    public static int cardStroke;
    public static int panel;
    public static int text;
    public static int textDim;
    public static int accent;
    public static int accentSoft;
    public static int good;
    public static int track;
    public static int divider;

    private Theme() {
    }

    public static void load(Context context) {
        final SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        mode = p.getInt("mode", MODE_SYSTEM);
        resolveDark(context);
        apply();
    }

    /** 按当前模式（或系统 uiMode）决定 dark，并落盘。 */
    public static void setMode(Context context, int newMode) {
        mode = newMode;
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt("mode", mode).apply();
        resolveDark(context);
        apply();
    }

    public static void toggle(Context context) {
        setMode(context, dark ? MODE_LIGHT : MODE_DARK);
    }

    public static boolean followsSystem() {
        return mode == MODE_SYSTEM;
    }

    private static void resolveDark(Context context) {
        if (mode == MODE_SYSTEM) {
            final int uiMode = context.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK;
            dark = uiMode == Configuration.UI_MODE_NIGHT_YES;
        } else {
            dark = mode == MODE_DARK;
        }
    }

    public static void apply() {
        if (dark) {
            background = 0xFF0E1116;
            card = 0xFF161A20;
            cardStroke = 0xFF252B33;
            panel = 0xFF10141A;
            text = 0xFFE8EBEF;
            textDim = 0xFF8C97A5;
            accent = 0xFF4CC2FF;
            accentSoft = 0x224CC2FF;
            good = 0xFF56D364;
            track = 0xFF2A313A;
            divider = 0xFF222932;
        } else {
            background = 0xFFF1F4F8;
            card = 0xFFFFFFFF;
            cardStroke = 0xFFD9E0E8;
            panel = 0xFFF7F9FC;
            text = 0xFF141A21;
            textDim = 0xFF5D6875;
            accent = 0xFF0B7EA4;
            accentSoft = 0x1A0B7EA4;
            good = 0xFF1E9E4A;
            track = 0xFFD4DBE3;
            divider = 0xFFE6EBF1;
        }
    }

    /** 折线配色（多核时按序取用）。 */
    public static final int[] SERIES_DARK = {
            0xFF4CC2FF, 0xFF7BD88F, 0xFFFFC857, 0xFFFF8A65,
            0xFFB388FF, 0xFF4DD0E1, 0xFFF06292, 0xFF9CCC65,
            0xFF64B5F6, 0xFFDCE775, 0xFFFFB74D, 0xFF4DB6AC,
            0xFFBA68C8, 0xFF90A4AE, 0xFFAED581, 0xFFE57373
    };

    public static final int[] SERIES_LIGHT = {
            0xFF0277BD, 0xFF2E7D32, 0xFFEF6C00, 0xFFC62828,
            0xFF6A1B9A, 0xFF00695C, 0xFFAD1457, 0xFF558B2F,
            0xFF1565C0, 0xFF827717, 0xFFE65100, 0xFF00838F,
            0xFF7B1FA2, 0xFF455A64, 0xFF33691E, 0xFFB71C1C
    };

    public static int[] series() {
        return dark ? SERIES_DARK : SERIES_LIGHT;
    }
}
