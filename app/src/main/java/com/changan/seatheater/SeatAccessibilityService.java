package com.changan.seatheater;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.graphics.Path;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class SeatAccessibilityService extends AccessibilityService {
    private static final String TAG = "SeatAccessibility";
    public static final int ZONE_DRIVER = 1;
    public static final int ZONE_PASSENGER = 4;
    public static final int ZONE_BOTH = 5;

    private static volatile SeatAccessibilityService instance;
    private static volatile String lastWindowDump = "Откройте один раз «Штатный климат», чтобы служба считала кнопки.";
    private static volatile String lastActionLog = "Ожидание команды";

    private final Handler handler = new Handler(Looper.getMainLooper());

    public static boolean isConnected() {
        return instance != null;
    }

    public static SeatAccessibilityService getInstance() {
        return instance;
    }

    public static String getLastWindowDump() {
        return lastWindowDump;
    }

    public static String getLastActionLog() {
        return lastActionLog;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        lastActionLog = "Служба Спецвозможностей активна";
        Log.d(TAG, lastActionLog);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        CharSequence pkg = event.getPackageName();
        if (pkg == null) return;
        String pkgName = pkg.toString();
        if (ChanganVehicleProperties.PKG_STOCK_CLIMATE.equals(pkgName)
                || ChanganVehicleProperties.PKG_FALLBACK_CLIMATE.equals(pkgName)) {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null) {
                captureTreeDump(root, pkgName);
            }
        }
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        if (instance == this) {
            instance = null;
        }
    }

    public void triggerSeatHeat(final int zone, final int tapsDriver, final int tapsPassenger, final boolean returnBack) {
        triggerSeatControl(false, zone, tapsDriver, tapsPassenger, returnBack);
    }

    public void triggerSeatVent(final int zone, final int tapsDriver, final int tapsPassenger, final boolean returnBack) {
        triggerSeatControl(true, zone, tapsDriver, tapsPassenger, returnBack);
    }

    private void triggerSeatControl(final boolean isVent, final int zone, final int tapsDriver, final int tapsPassenger, final boolean returnBack) {
        if (tapsDriver <= 0 && tapsPassenger <= 0) return;

        handler.removeCallbacksAndMessages(null);
        lastActionLog = "Запуск штатного климата (DeepLink)...";
        if (!launchClimateApp()) {
            lastActionLog = "Не удалось открыть штатный климат";
            return;
        }

        handler.postDelayed(() -> ensureSeatsTabAndTap(isVent, zone, tapsDriver, tapsPassenger, returnBack, 0), 550L);
    }

    public void triggerClimateAction(final String label, final String[] tabKeywords, final String[] nodeKeywords, final boolean returnBack) {
        handler.removeCallbacksAndMessages(null);
        lastActionLog = "Выполнение команды: " + label;
        if (!launchClimateApp()) {
            lastActionLog = "Не удалось открыть штатный климат";
            return;
        }

        handler.postDelayed(() -> findAndClickClimateNode(label, tabKeywords, nodeKeywords, returnBack, 0), 550L);
    }

    private void findAndClickClimateNode(final String label, final String[] tabKeywords, final String[] nodeKeywords, final boolean returnBack, final int attempt) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            if (attempt < 4) {
                handler.postDelayed(() -> findAndClickClimateNode(label, tabKeywords, nodeKeywords, returnBack, attempt + 1), 320L);
            } else {
                lastActionLog = "Окно климата не отдало дерево кнопок";
            }
            return;
        }

        captureTreeDump(root, root.getPackageName() != null ? root.getPackageName().toString() : "climate");

        if (clickNodeByKeywords(root, nodeKeywords)) {
            lastActionLog = "Нажато в климате: " + label;
            if (returnBack) {
                handler.postDelayed(() -> performGlobalAction(GLOBAL_ACTION_BACK), 350L);
            }
            return;
        }

        if (tabKeywords != null && tabKeywords.length > 0 && attempt == 0) {
            if (clickNodeByKeywords(root, tabKeywords)) {
                handler.postDelayed(() -> findAndClickClimateNode(label, null, nodeKeywords, returnBack, 1), 420L);
                return;
            }
        }

        if (attempt < 2) {
            handler.postDelayed(() -> findAndClickClimateNode(label, tabKeywords, nodeKeywords, returnBack, attempt + 1), 350L);
        } else {
            lastActionLog = "Кнопка «" + label + "» не найдена по тексту/ID — см. Карту климата";
        }
    }

    private boolean launchClimateApp() {
        try {
            Intent deepLink = new Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse(ChanganVehicleProperties.DEEP_LINK_STOCK_CLIMATE)
            );
            deepLink.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            startActivity(deepLink);
            return true;
        } catch (Throwable ignored) {
        }
        try {
            Intent intent = getPackageManager().getLaunchIntentForPackage(ChanganVehicleProperties.PKG_STOCK_CLIMATE);
            if (intent == null) {
                intent = getPackageManager().getLaunchIntentForPackage(ChanganVehicleProperties.PKG_FALLBACK_CLIMATE);
            }
            if (intent == null) return false;
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            startActivity(intent);
            return true;
        } catch (Throwable t) {
            lastActionLog = "Ошибка запуска климата: " + t.getMessage();
            return false;
        }
    }

    private void ensureSeatsTabAndTap(final boolean isVent, final int zone, final int tapsDriver, final int tapsPassenger, final boolean returnBack, final int attempt) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            if (attempt < 3) {
                handler.postDelayed(() -> ensureSeatsTabAndTap(isVent, zone, tapsDriver, tapsPassenger, returnBack, attempt + 1), 350L);
            } else {
                lastActionLog = "Переключение во вкладку Сиденья по координатам...";
                tapSeatsTabByRatio(() -> handler.postDelayed(() -> executeSeatTaps(isVent, zone, tapsDriver, tapsPassenger, returnBack), 420L));
            }
            return;
        }

        captureTreeDump(root, root.getPackageName() != null ? root.getPackageName().toString() : "climate");

        List<AccessibilityNodeInfo> seatNodes = findSeatNodes(root, isVent);
        if (!seatNodes.isEmpty()) {
            executeSeatTaps(isVent, zone, tapsDriver, tapsPassenger, returnBack);
            return;
        }

        boolean clickedTab = clickNodeByKeywords(root, new String[]{"Сиденья", "Сиденье", "Seats", "Seat"});
        if (clickedTab) {
            lastActionLog = "Открыта вкладка Сиденья";
            handler.postDelayed(() -> executeSeatTaps(isVent, zone, tapsDriver, tapsPassenger, returnBack), 450L);
        } else if (attempt == 0) {
            lastActionLog = "Переход во вкладку Сиденья по координатам...";
            tapSeatsTabByRatio(() -> handler.postDelayed(() -> executeSeatTaps(isVent, zone, tapsDriver, tapsPassenger, returnBack), 420L));
        } else {
            executeSeatTaps(isVent, zone, tapsDriver, tapsPassenger, returnBack);
        }
    }

    private void executeSeatTaps(final boolean isVent, final int zone, final int tapsDriver, final int tapsPassenger, final boolean returnBack) {
        List<Runnable> queue = new ArrayList<>();

        if (zone == ZONE_DRIVER || zone == ZONE_BOTH) {
            for (int i = 0; i < tapsDriver; i++) {
                queue.add(() -> tapSeatZone(isVent, true));
            }
        }
        if (zone == ZONE_PASSENGER || zone == ZONE_BOTH) {
            for (int i = 0; i < tapsPassenger; i++) {
                queue.add(() -> tapSeatZone(isVent, false));
            }
        }

        if (queue.isEmpty()) return;

        long delay = 0L;
        for (Runnable step : queue) {
            handler.postDelayed(step, delay);
            delay += 280L;
        }

        if (returnBack) {
            handler.postDelayed(() -> {
                performGlobalAction(GLOBAL_ACTION_BACK);
                lastActionLog = isVent ? "Вентиляция переключена" : "Подогрев переключён";
            }, delay + 320L);
        } else {
            handler.postDelayed(() -> lastActionLog = isVent ? "Вентиляция переключена" : "Подогрев переключён", delay + 100L);
        }
    }

    private void tapSeatZone(boolean isVent, boolean isDriver) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null) {
            List<AccessibilityNodeInfo> seatNodes = findSeatNodes(root, isVent);
            if (!seatNodes.isEmpty()) {
                Collections.sort(seatNodes, new Comparator<AccessibilityNodeInfo>() {
                    @Override
                    public int compare(AccessibilityNodeInfo a, AccessibilityNodeInfo b) {
                        Rect ra = new Rect();
                        Rect rb = new Rect();
                        a.getBoundsInScreen(ra);
                        b.getBoundsInScreen(rb);
                        return Integer.compare(ra.centerX(), rb.centerX());
                    }
                });

                AccessibilityNodeInfo target = null;
                if (seatNodes.size() >= 2) {
                    target = isDriver ? seatNodes.get(0) : seatNodes.get(seatNodes.size() - 1);
                } else {
                    Rect r = new Rect();
                    seatNodes.get(0).getBoundsInScreen(r);
                    int screenW = getScreenWidth();
                    if ((isDriver && r.centerX() < screenW / 2) || (!isDriver && r.centerX() >= screenW / 2)) {
                        target = seatNodes.get(0);
                    }
                }

                if (target != null && clickSelfOrParent(target)) {
                    lastActionLog = (isVent ? "Вентиляция: " : "Подогрев: ") + (isDriver ? "Водитель" : "Пассажир");
                    return;
                }
            }
        }

        float xRatio = isDriver ? 0.20f : 0.79f;
        float yRatio = isVent ? 0.68f : 0.55f;
        lastActionLog = "Тап по координатам: " + (isDriver ? "Водитель" : "Пассажир");
        tapRatio(xRatio, yRatio, null);
    }

    private void tapSeatsTabByRatio(Runnable after) {
        tapRatio(0.365f, 0.18f, after);
    }

    private void tapRatio(float xRatio, float yRatio, final Runnable after) {
        int w = getScreenWidth();
        int h = getScreenHeight();
        float x = w * xRatio;
        float y = h * yRatio;

        Path path = new Path();
        path.moveTo(x, y);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 60))
                .build();

        dispatchGesture(gesture, new GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription gestureDescription) {
                if (after != null) after.run();
            }

            @Override
            public void onCancelled(GestureDescription gestureDescription) {
                if (after != null) after.run();
            }
        }, null);
    }

    private int getScreenWidth() {
        DisplayMetrics dm = new DisplayMetrics();
        WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm != null) wm.getDefaultDisplay().getRealMetrics(dm);
        return dm.widthPixels > 0 ? dm.widthPixels : 1920;
    }

    private int getScreenHeight() {
        DisplayMetrics dm = new DisplayMetrics();
        WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm != null) wm.getDefaultDisplay().getRealMetrics(dm);
        return dm.heightPixels > 0 ? dm.heightPixels : 720;
    }

    private List<AccessibilityNodeInfo> findSeatNodes(AccessibilityNodeInfo root, boolean isVent) {
        List<AccessibilityNodeInfo> result = new ArrayList<>();
        collectSeatNodes(root, isVent, result);
        return result;
    }

    private void collectSeatNodes(AccessibilityNodeInfo node, boolean isVent, List<AccessibilityNodeInfo> out) {
        if (node == null) return;
        String tLow = node.getText() != null ? node.getText().toString().toLowerCase() : "";
        String dLow = node.getContentDescription() != null ? node.getContentDescription().toString().toLowerCase() : "";
        String idLow = node.getViewIdResourceName() != null ? node.getViewIdResourceName().toLowerCase() : "";

        boolean match;
        if (isVent) {
            match = tLow.contains("вентил") || dLow.contains("вентил")
                    || tLow.contains("vent") || dLow.contains("vent")
                    || idLow.contains("vent") || idLow.contains("cool");
        } else {
            match = tLow.contains("подогрев") || dLow.contains("подогрев")
                    || tLow.contains("heat") || dLow.contains("heat")
                    || idLow.contains("seat_heat") || idLow.contains("seatheat") || idLow.contains("warm");
        }

        if (match) {
            out.add(node);
        }

        for (int i = 0; i < node.getChildCount(); i++) {
            collectSeatNodes(node.getChild(i), isVent, out);
        }
    }

    private boolean clickNodeByKeywords(AccessibilityNodeInfo node, String[] keywords) {
        if (node == null || keywords == null) return false;
        String t = node.getText() != null ? node.getText().toString().trim().toLowerCase() : "";
        String d = node.getContentDescription() != null ? node.getContentDescription().toString().trim().toLowerCase() : "";
        String id = node.getViewIdResourceName() != null ? node.getViewIdResourceName().toLowerCase() : "";

        for (String kw : keywords) {
            String low = kw.toLowerCase();
            if (t.equals(low) || d.equals(low) || t.contains(low) || d.contains(low) || id.contains(low)) {
                if (clickSelfOrParent(node)) return true;
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            if (clickNodeByKeywords(node.getChild(i), keywords)) return true;
        }
        return false;
    }

    private boolean clickSelfOrParent(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo current = node;
        for (int depth = 0; depth < 4 && current != null; depth++) {
            if (current.isClickable() && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true;
            }
            current = current.getParent();
        }
        Rect r = new Rect();
        node.getBoundsInScreen(r);
        if (!r.isEmpty()) {
            tapRatio((float) r.centerX() / getScreenWidth(), (float) r.centerY() / getScreenHeight(), null);
            return true;
        }
        return false;
    }

    private void captureTreeDump(AccessibilityNodeInfo root, String pkgName) {
        StringBuilder sb = new StringBuilder();
        sb.append("Окно климата: ").append(pkgName).append("\n");
        int[] count = new int[]{0};
        dumpNodeRecursive(root, 0, sb, count);
        lastWindowDump = sb.toString();
    }

    private void dumpNodeRecursive(AccessibilityNodeInfo node, int depth, StringBuilder sb, int[] count) {
        if (node == null || count[0] >= 80) return;
        CharSequence text = node.getText();
        CharSequence desc = node.getContentDescription();
        String id = node.getViewIdResourceName();
        boolean clickable = node.isClickable();

        if (text != null || desc != null || id != null || clickable) {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            for (int i = 0; i < depth; i++) sb.append(" ");
            sb.append(node.getClassName() != null ? node.getClassName().toString().replace("android.widget.", "") : "View");
            if (id != null) sb.append(" id=").append(id);
            if (text != null) sb.append(" text='").append(text).append("'");
            if (desc != null) sb.append(" desc='").append(desc).append("'");
            if (clickable) sb.append(" [click]");
            sb.append(" ").append(r.toShortString()).append("\n");
            count[0]++;
        }

        for (int i = 0; i < node.getChildCount(); i++) {
            dumpNodeRecursive(node.getChild(i), depth + 1, sb, count);
        }
    }
}
