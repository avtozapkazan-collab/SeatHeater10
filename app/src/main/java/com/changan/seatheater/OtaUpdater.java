package com.changan.seatheater;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class OtaUpdater {
    private static final String PREF_OTA_REPO = "ota_repo";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private OtaUpdater() {
    }

    public static String getRepo(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("seat_prefs", Context.MODE_PRIVATE);
        String saved = prefs.getString(PREF_OTA_REPO, "");
        if (saved != null && !saved.trim().isEmpty()) {
            return normalizeRepo(saved);
        }
        return normalizeRepo(BuildConfig.GITHUB_REPO);
    }

    public static void saveRepo(Context context, String repo) {
        context.getSharedPreferences("seat_prefs", Context.MODE_PRIVATE)
                .edit()
                .putString(PREF_OTA_REPO, normalizeRepo(repo))
                .apply();
    }

    public static String formatButtonLabel(Context context) {
        String repo = getRepo(context);
        if (repo.isEmpty()) {
            return "ОБНОВЛЕНИЕ ПО ВОЗДУХУ (v" + BuildConfig.VERSION_NAME + " · задать GitHub)";
        }
        return "ПРОВЕРИТЬ ОБНОВЛЕНИЕ ПО ВОЗДУХУ (v" + BuildConfig.VERSION_NAME + ")";
    }

    public static void showRepoDialog(Activity activity, Runnable onSaved) {
        EditText input = new EditText(activity);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("логин/репозиторий (например user/seat-heater)");
        String current = getRepo(activity);
        if (!current.isEmpty()) {
            input.setText(current);
            input.setSelection(current.length());
        }

        LinearLayout wrap = new LinearLayout(activity);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(36, 16, 36, 8);
        wrap.addView(input);

        new AlertDialog.Builder(activity)
                .setTitle("Репозиторий GitHub для OTA")
                .setMessage("Укажите owner/repo или ссылку на GitHub, откуда скачивать свежие релизы:")
                .setView(wrap)
                .setPositiveButton("Сохранить", (d, w) -> {
                    saveRepo(activity, input.getText().toString());
                    if (onSaved != null) onSaved.run();
                    Toast.makeText(activity, "Репозиторий сохранён", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    public static void checkForUpdate(Activity activity, boolean manual) {
        String repo = getRepo(activity);
        if (repo.isEmpty()) {
            if (manual) {
                showRepoDialog(activity, () -> checkForUpdate(activity, true));
            }
            return;
        }

        if (manual) {
            Toast.makeText(activity, "Проверка обновлений (" + repo + ")...", Toast.LENGTH_SHORT).show();
        }

        IO.execute(() -> {
            try {
                String apiUrl = "https://api.github.com/repos/" + repo + "/releases/latest";
                String jsonRaw = httpGetText(apiUrl);
                JSONObject release = new JSONObject(jsonRaw);

                String tagName = release.optString("tag_name", "");
                String releaseNotes = release.optString("body", "");
                JSONArray assets = release.optJSONArray("assets");
                if (assets == null || assets.length() == 0) {
                    if (manual) {
                        MAIN.post(() -> Toast.makeText(activity, "В последнем релизе нет APK-файла", Toast.LENGTH_LONG).show());
                    }
                    return;
                }

                String apkUrl = null;
                String versionJsonUrl = null;
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject asset = assets.optJSONObject(i);
                    if (asset == null) continue;
                    String name = asset.optString("name", "");
                    String url = asset.optString("browser_download_url", "");
                    if (name.endsWith(".apk")) {
                        apkUrl = url;
                    } else if ("version.json".equalsIgnoreCase(name)) {
                        versionJsonUrl = url;
                    }
                }

                if (apkUrl == null || apkUrl.isEmpty()) {
                    if (manual) {
                        MAIN.post(() -> Toast.makeText(activity, "APK не найден в релизе " + tagName, Toast.LENGTH_LONG).show());
                    }
                    return;
                }

                int remoteCode = parseVersionCodeFromTag(tagName);
                String remoteName = tagName.startsWith("v") ? tagName.substring(1) : tagName;

                if (versionJsonUrl != null && !versionJsonUrl.isEmpty()) {
                    try {
                        JSONObject ver = new JSONObject(httpGetText(versionJsonUrl));
                        int vc = ver.optInt("versionCode", -1);
                        if (vc > 0) remoteCode = vc;
                        String vn = ver.optString("versionName", "");
                        if (!vn.isEmpty()) remoteName = vn;
                    } catch (Throwable ignored) {
                    }
                }

                final int finalRemoteCode = remoteCode;
                final String finalRemoteName = remoteName.isEmpty() ? ("#" + remoteCode) : remoteName;
                final String finalApkUrl = apkUrl;

                if (finalRemoteCode > BuildConfig.VERSION_CODE) {
                    MAIN.post(() -> {
                        if (activity.isFinishing() || activity.isDestroyed()) return;
                        String msg = "Установлена версия: v" + BuildConfig.VERSION_NAME
                                + " (код " + BuildConfig.VERSION_CODE + ")\n"
                                + "Новая версия: v" + finalRemoteName
                                + " (код " + finalRemoteCode + ")";
                        if (!releaseNotes.isEmpty()) {
                            msg += "\n\n" + releaseNotes;
                        }
                        new AlertDialog.Builder(activity)
                                .setTitle("Доступно обновление по воздуху")
                                .setMessage(msg)
                                .setPositiveButton("Скачать и установить", (d, w) -> downloadAndInstall(activity, finalApkUrl, finalRemoteName))
                                .setNegativeButton("Позже", null)
                                .show();
                    });
                } else if (manual) {
                    MAIN.post(() -> {
                        if (activity.isFinishing() || activity.isDestroyed()) return;
                        Toast.makeText(
                                activity,
                                "У вас актуальная версия v" + BuildConfig.VERSION_NAME,
                                Toast.LENGTH_SHORT
                        ).show();
                    });
                }
            } catch (Throwable t) {
                if (manual) {
                    String err = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                    MAIN.post(() -> {
                        if (activity.isFinishing() || activity.isDestroyed()) return;
                        Toast.makeText(activity, "Ошибка проверки OTA: " + err, Toast.LENGTH_LONG).show();
                    });
                }
            }
        });
    }

    private static void downloadAndInstall(Activity activity, String apkUrl, String versionLabel) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(
                    activity,
                    "Разрешите установку обновлений для UNI-S Климат и нажмите ещё раз",
                    Toast.LENGTH_LONG
            ).show();
            try {
                Intent permIntent = new Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName())
                );
                activity.startActivity(permIntent);
            } catch (Throwable ignored) {
            }
            return;
        }

        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 24, 40, 24);

        TextView tvProgress = new TextView(activity);
        tvProgress.setText("Загрузка обновления v" + versionLabel + "...");
        box.addView(tvProgress);

        ProgressBar progressBar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setIndeterminate(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lp.topMargin = 20;
        box.addView(progressBar, lp);

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("Обновление по воздуху")
                .setView(box)
                .setCancelable(false)
                .create();
        dialog.show();

        IO.execute(() -> {
            HttpURLConnection conn = null;
            try {
                File dir = new File(activity.getCacheDir(), "updates");
                if (!dir.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    dir.mkdirs();
                }
                File outFile = new File(dir, "update.apk");
                if (outFile.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    outFile.delete();
                }

                conn = openFollowingRedirects(apkUrl, false);
                int total = conn.getContentLength();
                try (InputStream in = conn.getInputStream();
                     FileOutputStream out = new FileOutputStream(outFile)) {
                    byte[] buf = new byte[16384];
                    long downloaded = 0;
                    int lastPct = -1;
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        out.write(buf, 0, n);
                        downloaded += n;
                        if (total > 0) {
                            int pct = (int) Math.min(100, (downloaded * 100L) / total);
                            if (pct != lastPct) {
                                lastPct = pct;
                                final int showPct = pct;
                                MAIN.post(() -> {
                                    progressBar.setIndeterminate(false);
                                    progressBar.setProgress(showPct);
                                    tvProgress.setText("Загрузка v" + versionLabel + ": " + showPct + "%");
                                });
                            }
                        }
                    }
                    out.flush();
                }

                MAIN.post(() -> {
                    if (dialog.isShowing()) dialog.dismiss();
                    launchApkInstaller(activity, outFile);
                });
            } catch (Throwable t) {
                String err = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                MAIN.post(() -> {
                    if (dialog.isShowing()) dialog.dismiss();
                    Toast.makeText(activity, "Не удалось скачать обновление: " + err, Toast.LENGTH_LONG).show();
                });
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    private static void launchApkInstaller(Activity activity, File apkFile) {
        try {
            Uri uri = FileProvider.getUriForFile(
                    activity,
                    activity.getPackageName() + ".fileprovider",
                    apkFile
            );
            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(uri, "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(install);
        } catch (Throwable t) {
            Toast.makeText(
                    activity,
                    "Ошибка запуска установщика: " + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()),
                    Toast.LENGTH_LONG
            ).show();
        }
    }

    private static String httpGetText(String urlStr) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = openFollowingRedirects(urlStr, true);
            int code = conn.getResponseCode();
            InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            StringBuilder sb = new StringBuilder();
            if (stream != null) {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line).append('\n');
                    }
                }
            }
            if (code >= 400) {
                throw new IllegalStateException("HTTP " + code);
            }
            return sb.toString();
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static HttpURLConnection openFollowingRedirects(String urlStr, boolean isApi) throws Exception {
        String current = urlStr;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(20000);
            conn.setRequestProperty("User-Agent", "UniS-Climate-OTA");
            if (isApi) {
                conn.setRequestProperty("Accept", "application/vnd.github+json");
            }
            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_MOVED_PERM
                    || code == HttpURLConnection.HTTP_MOVED_TEMP
                    || code == HttpURLConnection.HTTP_SEE_OTHER
                    || code == 307
                    || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.isEmpty()) {
                    throw new IllegalStateException("Empty redirect");
                }
                current = new URL(new URL(current), loc).toString();
                continue;
            }
            return conn;
        }
        throw new IllegalStateException("Too many redirects");
    }

    private static int parseVersionCodeFromTag(String tag) {
        if (tag == null || tag.isEmpty()) return 0;
        String clean = tag.startsWith("v") ? tag.substring(1) : tag;
        int dot = clean.lastIndexOf('.');
        if (dot >= 0 && dot + 1 < clean.length()) {
            try {
                return 100 + Integer.parseInt(clean.substring(dot + 1).replaceAll("\\D+", ""));
            } catch (NumberFormatException ignored) {
            }
        }
        return 0;
    }

    private static String normalizeRepo(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        s = s.replace("https://github.com/", "").replace("http://github.com/", "");
        if (s.endsWith(".git")) s = s.substring(0, s.length() - 4);
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }
}
