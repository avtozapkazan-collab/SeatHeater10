package com.changan.seatheater;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

public final class AppChangelog {
    private static final String PREF_LAST_SEEN_VERSION = "last_seen_changelog_version";
    public static final int CURRENT_CHANGELOG_REV = 35;

    public static final class ReleaseEntry {
        public final String version;
        public final String title;
        public final String[] items;

        public ReleaseEntry(String version, String title, String[] items) {
            this.version = version;
            this.title = title;
            this.items = items;
        }
    }

    public static final ReleaseEntry[] ENTRIES = new ReleaseEntry[]{
            new ReleaseEntry(
                    "v3.5",
                    "Подогрев лобового, реальный CAN и живой ползунок",
                    new String[]{
                            "Кнопка «ПОДОГРЕВ ЛОБ.» — электрообогрев лобового стекла нитями (0x21403456, 1=ВКЛ / 2=ВЫКЛ, Area 0x1000000), отдельно от воздушного обдува «ОБДУВ ЛОБ.» (0x13400504).",
                            "Синхронизация со штатным климатом в реальном времени — исправлен Proxy-колбэк CarHvacManager (hashCode/equals) и добавлена живая подкачка ACK/температуры: изменение скорости и градусов со штатных кнопок сразу видно в приложении.",
                            "Ползунок скорости вентилятора — при нажатии «−/+» и перетаскивании слайдер плавно двигается и больше не залипает на старом ACK.",
                            "Реальная температура мотора (0x21403200) — точная CAN-формула (raw * 0.75) - 48 (71°C вместо 119°C).",
                            "Кнопка «Очистить лаунчер» в шапке — выгружает из памяти только штатный лаунчер Changan и показывает освобождённую RAM.",
                            "Встроенный журнал «Что нового» — история обновлений всегда под рукой внутри приложения."
                    }
            ),
            new ReleaseEntry(
                    "v3.4",
                    "Управление по дампам car_log и OTA по воздуху",
                    new String[]{
                            "Скорость обдува (0x25401908 кодами 9/10) и сброс 0x15400514 = 0 при POWER OFF.",
                            "Температура климата 17.5 (LO) .. 32.5 (HI) через Area 0x1 и исправление свайпов SeekBar.",
                            "Датчики салона и улицы (0x2840191a по (raw * 0.5) - 40) + ожидание датчика при автозапуске сидений.",
                            "Режимы обдува 1..5 (5 = лоб.+ноги), MAX A/C, переключатели 2/1/3 и синхронизация табло 0x21401907.",
                            "Упрощённая плавающая кнопка ВКЛ/ВЫКЛ подогрева и обновление по воздуху (OTA) из GitHub Releases."
                    }
            )
    };

    private AppChangelog() {
    }

    public static void showIfUpdated(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        SharedPreferences prefs = activity.getSharedPreferences("seat_prefs", Context.MODE_PRIVATE);
        int seenRev = prefs.getInt(PREF_LAST_SEEN_VERSION, 0);
        if (seenRev < CURRENT_CHANGELOG_REV) {
            prefs.edit().putInt(PREF_LAST_SEEN_VERSION, CURRENT_CHANGELOG_REV).apply();
            showDialog(activity, true);
        }
    }

    public static void showDialog(Activity activity, boolean onlyLatestHighlight) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;

        ScrollView sv = new ScrollView(activity);
        sv.setPadding(36, 20, 36, 16);

        TextView tv = new TextView(activity);
        tv.setText(buildFormattedChangelog());
        tv.setTextSize(14f);
        tv.setLineSpacing(4f, 1.15f);
        tv.setTextColor(Color.parseColor("#E3E7F0"));
        sv.addView(tv);

        String title = onlyLatestHighlight
                ? "Обновлено до v" + BuildConfig.VERSION_NAME + " — что нового"
                : "История обновлений (установлена v" + BuildConfig.VERSION_NAME + ")";

        new AlertDialog.Builder(activity)
                .setTitle(title)
                .setView(sv)
                .setPositiveButton("Понятно", null)
                .show();
    }

    public static String buildFormattedChangelog() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ENTRIES.length; i++) {
            ReleaseEntry entry = ENTRIES[i];
            if (i > 0) sb.append("\n\n");
            sb.append(entry.version).append(" — ").append(entry.title).append("\n");
            for (String item : entry.items) {
                sb.append("\n• ").append(item);
            }
        }
        return sb.toString();
    }
}
