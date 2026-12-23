package com.example.unfollow;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.util.DisplayMetrics;
import android.os.Build;
import android.view.*;
import android.view.accessibility.*;
import android.widget.*;
import java.util.*;

public class UnfollowService extends AccessibilityService {
    private static final List<String> LABELS = Arrays.asList(
            "الأصدقاء", "following", "friends", "أتابعه", "تتابعه", "متابَع", "متابع", "أصدقاء", "الأصدقاء");
    private static final int LIMIT = 150;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Random r = new Random();
    private Button floating;
    private boolean running;
    private int count, empty;

    static final Set<String> found = new LinkedHashSet<>();
    static final Set<String> selected = new HashSet<>();
    private final Set<String> done = new HashSet<>();

    static final Map<String, Bitmap> photos = new HashMap<>();

    private final Runnable step = new Runnable() {
        @Override public void run() {
            if (!running) return;
            if (!selected.isEmpty() || Build.VERSION.SDK_INT < 30) { work(null); return; }
            // لقطة شاشة لقص صور الحسابات
            takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
                @Override public void onSuccess(ScreenshotResult res) {
                    Bitmap hw = Bitmap.wrapHardwareBuffer(res.getHardwareBuffer(), res.getColorSpace());
                    Bitmap copy = hw == null ? null : hw.copy(Bitmap.Config.ARGB_8888, false);
                    res.getHardwareBuffer().close();
                    work(copy);
                }
                @Override public void onFailure(int code) { work(null); }
            });
        }
    };

    private void work(Bitmap shot) {
            if (!running) return;
            AccessibilityNodeInfo root = getRootInActiveWindow();
            String pkg = root == null ? "" : String.valueOf(root.getPackageName());
            if (!pkg.startsWith("com.zhiliaoapp.musically") && !pkg.startsWith("com.ss.android.ugc") && !pkg.contains("tiktok")) {
                stop("توقف: تيك توك غير مفتوح " + pkg);
                return;
            }
            boolean removing = !selected.isEmpty();
            boolean progress = false;
            DisplayMetrics m = getResources().getDisplayMetrics();
            List<int[]> ys = new ArrayList<>();
            List<String> texts = new ArrayList<>();
            List<Integer> skip = new ArrayList<>();
            collect(root, m, ys, texts, skip);
            Integer[] order = new Integer[ys.size()];
            for (int i = 0; i < order.length; i++) order[i] = i;
            Arrays.sort(order, (x, y) -> ys.get(x)[0] - ys.get(y)[0]);
            AccessibilityNodeInfo header = byText(root, "حسابات مقترحة", "Suggested accounts");
            int limitY = m.heightPixels;
            if (header != null && header.isVisibleToUser()) {
                Rect hr = new Rect();
                header.getBoundsInScreen(hr);
                limitY = hr.top;
            }
            // كل سطرين متقاربين (الاسم + المعرّف) = حساب واحد
            for (int i = 0; i + 1 < order.length; i++) {
                int top = ys.get(order[i])[0], bottom = ys.get(order[i + 1])[0];
                if (bottom - top > m.heightPixels * 4 / 100) continue;
                String sub = texts.get(order[i + 1]);
                String name = texts.get(order[i]) + " — " + sub;
                int y = (top + bottom) / 2;
                i++;
                boolean notFollowed = false;
                for (int sy : skip) notFollowed |= Math.abs(sy - y) < m.heightPixels * 3 / 100;
                if (bottom > limitY || sub.startsWith("صديق ل") || sub.equals("أشخاص قد تعرفهم")
                        || sub.equals("من جهات اتصالك")) continue;
                if (!removing) {
                    if (shot != null && !notFollowed && !photos.containsKey(name)) {
                        Bitmap a = avatar(shot, y);
                        if (a != null) photos.put(name, a);
                    }
                    if (!notFollowed) progress |= found.add(name);
                } else if (!notFollowed && selected.contains(name) && done.add(name)) {
                    int x = m.widthPixels * 17 / 100;
                    tap(x, y, x, y, 60);
                    h.postDelayed(() -> {
                        if (!running) return;
                        AccessibilityNodeInfo ok = byText(getRootInActiveWindow(), "إلغاء المتابعة", "Unfollow");
                        if (ok != null) {
                            Rect c = new Rect();
                            ok.getBoundsInScreen(c);
                            tap(c.centerX(), c.centerY(), c.centerX(), c.centerY(), 60);
                        }
                        count++;
                        empty = 0;
                        floating.setText("إيقاف (" + count + ")");
                        h.postDelayed(step, 2500 + r.nextInt(2000));
                    }, 1500);
                    return;
                }
            }
            empty = progress ? 0 : empty + 1;
            AccessibilityNodeInfo more = byText(root, "عرض المزيد", "See more");
            if (more != null && more.isVisibleToUser() && empty < 5) {
                Rect mr = new Rect();
                more.getBoundsInScreen(mr);
                tap(mr.centerX(), mr.centerY(), mr.centerX(), mr.centerY(), 60);
                h.postDelayed(step, 2500);
                return;
            }
            if (limitY < m.heightPixels && more == null) empty = 30; // نهاية القائمة
            if (removing && (count >= LIMIT || done.size() >= selected.size())) {
                selected.clear();
                stop("انتهى: " + count);
                return;
            }
            if (empty >= (removing ? 30 : 5)) {
                stop(removing ? "انتهى: " + count : "تم جمع " + found.size());
                if (!removing && found.isEmpty()) copyScreen(root);
                else if (!removing) startActivity(new Intent(this, ReviewActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return;
            }
            int w = getResources().getDisplayMetrics().widthPixels;
            int ht = getResources().getDisplayMetrics().heightPixels;
            tap(w / 2, ht * 3 / 4, w / 2, ht * 2 / 5, 900);
            h.postDelayed(step, 2000);
    }

    private static Bitmap avatar(Bitmap shot, int y) {
        int w = shot.getWidth(), size = w * 155 / 1000;
        int left = w * 844 / 1000 - size / 2, top = y - size / 2;
        if (top < 0 || top + size > shot.getHeight()) return null;
        return Bitmap.createScaledBitmap(Bitmap.createBitmap(shot, left, top, size, size), 120, 120, true);
    }

    private void press(String ar, String en, Runnable next) {
        if (!running) return;
        AccessibilityNodeInfo n = byText(getRootInActiveWindow(), ar, en);
        if (n == null) {
            stop("لم أجد: " + ar);
            return;
        }
        Rect b = new Rect();
        n.getBoundsInScreen(b);
        tap(b.centerX(), b.centerY(), b.centerX(), b.centerY(), 60);
        h.postDelayed(() -> { if (running) next.run(); }, 1500);
    }

    private AccessibilityNodeInfo byText(AccessibilityNodeInfo n, String ar, String en) {
        if (n == null) return null;
        String t = textOf(n);
        if (t.equals(ar) || t.equalsIgnoreCase(en)) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo f = byText(n.getChild(i), ar, en);
            if (f != null) return f;
        }
        return null;
    }

    private static String textOf(AccessibilityNodeInfo n) {
        CharSequence s = n.getText() != null ? n.getText() : n.getContentDescription();
        return s == null ? "" : s.toString().trim();
    }

    private void collect(AccessibilityNodeInfo n, DisplayMetrics m, List<int[]> ys,
                         List<String> texts, List<Integer> skip) {
        if (n == null) return;
        String t = textOf(n);
        if (!t.isEmpty() && n.isVisibleToUser()) {
            Rect b = new Rect();
            n.getBoundsInScreen(b);
            int y = b.centerY();
            if (y > m.heightPixels * 17 / 100 && y < m.heightPixels * 88 / 100
                    && b.height() < m.heightPixels * 5 / 100) {
                if (t.equals("متابعة") || t.equals("رد المتابعة")) skip.add(y);
                else if (!LABELS.contains(t) && b.centerX() > m.widthPixels * 3 / 10) {
                    ys.add(new int[]{y});
                    texts.add(t);
                }
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) collect(n.getChild(i), m, ys, texts, skip);
    }

    private void dump(AccessibilityNodeInfo n, StringBuilder out) {
        if (n == null || out.length() > 3000) return;
        if (!textOf(n).isEmpty()) out.append(textOf(n)).append(" | ");
        for (int i = 0; i < n.getChildCount(); i++) dump(n.getChild(i), out);
    }

    private void copyScreen(AccessibilityNodeInfo root) {
        StringBuilder out = new StringBuilder("SCREEN: ");
        dump(root, out);
        ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
                .setPrimaryClip(ClipData.newPlainText("screen", out));
        Toast.makeText(this, "لم أجد الحسابات. نُسخ تقرير، الصقه في المحادثة", Toast.LENGTH_LONG).show();
    }

    private void tap(int x1, int y1, int x2, int y2, int ms) {
        Path p = new Path();
        p.moveTo(x1, y1);
        p.lineTo(x2, y2);
        dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, ms)).build(), null, null);
    }

    private void stop(String msg) {
        running = false;
        h.removeCallbacksAndMessages(null);
        floating.setText("اجمع / نفّذ");
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }

    @Override protected void onServiceConnected() {
        floating = new Button(this);
        floating.setText("اجمع / نفّذ");
        floating.setOnClickListener(v -> {
            if (running) { stop("تم الإيقاف"); return; }
            running = true;
            count = 0;
            empty = 0;
            done.clear();
            if (selected.isEmpty()) { found.clear(); photos.clear(); }
            floating.setText("إيقاف");
            h.postDelayed(step, 1000);
        });
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(-2, -2,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.BOTTOM | Gravity.START;
        p.y = 40;
        ((WindowManager) getSystemService(WINDOW_SERVICE)).addView(floating, p);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }
    @Override public void onInterrupt() { }
    @Override public void onDestroy() { running = false; h.removeCallbacks(step); super.onDestroy(); }
}
