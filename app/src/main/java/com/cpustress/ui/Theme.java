package com.cpustress.ui;

import android.content.Context;

/**
 * 深色 / 浅色主题。切换后 Activity 会 recreate()，界面用新调色板重绘。
 * 颜色集中在这里，想换配色只改这一个文件。
 */
public final class Theme {

    private Theme() {
    }

    public static boolean dark = true;

    public static int background;
    public static int card;
    public static int cardStroke;
    public static int panel;      // 图表内部底色
    public static int text;
    public static int textDim;
    public static int accent;
    public static int accentSoft;
    public static int good;
    public static int track;      // 开关关闭时的轨道
    public static int divider;

    public static void load(Context context) {
        dark = context.getSharedPreferences("cpustress-ui", Context.MODE_PRIVATE)
                .getBoolean("dark", true);
        apply();
    }

    public static void toggle(Context context) {
        dark = !dark;
        context.getSharedPreferences("cpustress-ui", Context.MODE_PRIVATE)
                .edit().putBoolean("dark", dark).apply();
        apply();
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
