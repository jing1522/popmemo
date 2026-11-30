package com.coursebox;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 把一门课整包导出到手机公共存储：Download/课匣导出/<课程>/<格子>/ + manifest.json。
 * 纯复制，匣内原件不动；先在私有缓存里拼好整包，再逐个写进公共目录。
 */
public class CourseExport {

    private static final String BASE = "课匣导出";

    private interface Msg { void say(String s); }

    private static class Stop extends Exception {}

    public static void start(Activity a, Box box, Models.Course c) {
        if (Build.VERSION.SDK_INT < 29
            && a.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
               != PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 9001);
            Ui.warn(a, "请允许存储权限后再点一次导出");
            return;
        }

        final AlertDialog dlg = new AlertDialog.Builder(a)
            .setTitle("导出「" + c.name + "」")
            .setMessage("准备中…")
            .setNegativeButton("取消", null)
            .setCancelable(false)
            .create();
        dlg.show();

        final boolean[] stop = new boolean[1];
        dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> {
            stop[0] = true;
            dlg.setMessage("正在取消…");
        });

        new Thread(() -> {
            String msg;
            try {
                msg = run(a, box, c, stop, s -> a.runOnUiThread(() -> {
                    if (dlg.isShowing()) dlg.setMessage(s);
                }));
            } catch (Stop s) {
                msg = "已取消，没有留下文件";
            } catch (Throwable t) {
                msg = "导出失败：" + (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
            }
            final String out = msg;
            a.runOnUiThread(() -> {
                if (dlg.isShowing()) dlg.dismiss();
                if (!a.isFinishing()) Toast.makeText(a, out, Toast.LENGTH_LONG).show();
            });
        }, "coursebox-export").start();
    }

    private static String run(Activity a, Box box, Models.Course c, boolean[] stop, Msg msg) throws Exception {
        File temp = new File(a.getCacheDir(), "exp-" + System.nanoTime());
        List<Uri> placed = new ArrayList<>();
        boolean ok = false;
        try {
            File root = box.root();
            File work = new File(temp, safe(c.name));
            if (!work.mkdirs()) throw new Exception("临时目录建不出来");

            int total = 0;
            for (Models.Cat cat : c.cats) total += cat.items.size();
            int done = 0, exported = 0, catCount = 0;
            List<String> skipped = new ArrayList<>();
            StringBuilder cats = new StringBuilder();
            Map<String, Integer> catNames = new HashMap<>();

            for (Models.Cat cat : c.cats) {
                String dir = unique(safe(cat.name), catNames);
                File catDir = new File(work, dir);
                Map<String, Integer> used = new HashMap<>();
                StringBuilder items = new StringBuilder();
                int n = 0;
                for (Models.Item it : cat.items) {
                    if (stop[0]) throw new Stop();
                    done++;
                    msg.say("第 " + done + " / " + total + " 个：" + it.name);
                    File src = new File(root, it.rel);
                    if (!src.exists()) {
                        skipped.add("{\"rel\":" + q(dir + "/" + it.name) + ",\"reason\":\"文件已丢失\"}");
                        continue;
                    }
                    if (!catDir.exists() && !catDir.mkdirs()) throw new Exception("建不了格子目录");
                    String outName = unique(safe(it.name), used);
                    copy(src, new File(catDir, outName), stop);
                    if (items.length() > 0) items.append(',');
                    items.append("{\"name\":").append(q(outName))
                        .append(",\"rel\":").append(q(dir + "/" + outName))
                        .append(",\"size\":").append(it.size)
                        .append(",\"at\":").append(it.at)
                        .append(",\"sha\":").append(q(it.sha))
                        .append(",\"ext\":").append(q(ext(it.name)))
                        .append('}');
                    n++;
                    exported++;
                }
                if (n == 0) continue; // 空格子不建目录，也不进 manifest
                if (cats.length() > 0) cats.append(',');
                cats.append("{\"id\":").append(q(cat.id))
                    .append(",\"name\":").append(q(cat.name))
                    .append(",\"icon\":").append(q(cat.icon == null ? "" : cat.icon))
                    .append(",\"items\":[").append(items).append("]}");
                catCount++;
            }

            String manifest = "{\"app\":\"coursebox\",\"exportedAt\":" + System.currentTimeMillis()
                + ",\"version\":1"
                + ",\"course\":{\"id\":" + q(c.id) + ",\"name\":" + q(c.name) + "}"
                + ",\"cats\":[" + cats + "]"
                + ",\"counts\":{\"cats\":" + catCount + ",\"items\":" + exported + "}"
                + ",\"skipped\":[" + join(skipped) + "]}";
            FileOutputStream fos = new FileOutputStream(new File(work, "manifest.json"));
            fos.write(manifest.getBytes("UTF-8"));
            fos.close();
            if (stop[0]) throw new Stop();

            msg.say("写到手机存储…");
            ContentResolver cr = a.getContentResolver();
            String courseDir = safe(c.name);
            List<File> files = new ArrayList<>();
            collect(work, files);
            int k = 0;
            for (File f : files) {
                if (stop[0]) throw new Stop();
                String sub = f.getParentFile().getAbsolutePath().substring(work.getAbsolutePath().length());
                if (sub.startsWith("/") || sub.startsWith("\\")) sub = sub.substring(1);
                sub = sub.replace('\\', '/');
                String rel = "Download/" + BASE + "/" + courseDir + (sub.isEmpty() ? "" : "/" + sub) + "/";
                k++;
                msg.say("写入 " + k + " / " + files.size() + "：" + f.getName());
                Uri u = put(cr, rel, f);
                if (u != null) placed.add(u);
            }
            ok = true;
            String extra = skipped.isEmpty() ? "" : "，" + skipped.size() + " 份找不到已跳过";
            return "已导出 " + exported + " 份到 Download/" + BASE + "/" + courseDir + "/" + extra;
        } finally {
            if (!ok) {
                ContentResolver cr = a.getContentResolver();
                for (Uri u : placed) {
                    try { cr.delete(u, null, null); } catch (Exception ignored) {}
                }
            }
            deleteTree(temp);
        }
    }

    /** API 29+ 走 MediaStore；旧系统直接写公共 Download 目录 */
    private static Uri put(ContentResolver cr, String rel, File f) throws Exception {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Downloads.DISPLAY_NAME, f.getName());
            v.put(MediaStore.Downloads.RELATIVE_PATH, rel);
            v.put(MediaStore.Downloads.IS_PENDING, 1);
            Uri u = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (u == null) throw new Exception("建不了文件：" + f.getName());
            OutputStream os = cr.openOutputStream(u);
            pipe(new FileInputStream(f), os);
            ContentValues done = new ContentValues();
            done.put(MediaStore.Downloads.IS_PENDING, 0);
            cr.update(u, done, null, null);
            return u;
        }
        File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            rel.replaceFirst("^Download/", ""));
        if (!dir.exists() && !dir.mkdirs()) throw new Exception("建不了目录：" + dir.getName());
        pipe(new FileInputStream(f), new FileOutputStream(new File(dir, f.getName())));
        return null;
    }

    private static void pipe(java.io.InputStream in, OutputStream os) throws Exception {
        byte[] buf = new byte[64 * 1024];
        int r;
        while ((r = in.read(buf)) > 0) os.write(buf, 0, r);
        in.close();
        os.close();
    }

    /** 复制并校验长度，中途取消就删掉半截文件 */
    private static void copy(File src, File dst, boolean[] stop) throws Exception {
        FileInputStream in = new FileInputStream(src);
        FileOutputStream out = new FileOutputStream(dst);
        byte[] buf = new byte[64 * 1024];
        int r;
        while ((r = in.read(buf)) > 0) {
            if (stop[0]) {
                in.close();
                out.close();
                dst.delete();
                throw new Stop();
            }
            out.write(buf, 0, r);
        }
        in.close();
        out.close();
        if (dst.length() != src.length()) throw new Exception("复制不完整：" + src.getName());
    }

    private static void collect(File dir, List<File> out) {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) collect(f, out);
            else out.add(f);
        }
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] fs = f.listFiles();
        if (fs != null) for (File x : fs) deleteTree(x);
        f.delete();
    }

    /** Windows 不认这些字符，统一换掉；同时去掉结尾的点和空格 */
    private static String safe(String s) {
        if (s == null) return "未命名";
        String r = s.trim().replaceAll("[\\\\/:*?\"<>|\\r\\n]", "_");
        r = r.replaceAll("[. ]+$", "");
        if (r.isEmpty()) return "未命名";
        return r.length() > 80 ? r.substring(0, 80) : r;
    }

    /** 同一目录下重名加 (1)(2)，保证不互相覆盖 */
    private static String unique(String name, Map<String, Integer> used) {
        String key = name.toLowerCase();
        Integer n = used.get(key);
        if (n == null) {
            used.put(key, 1);
            return name;
        }
        used.put(key, n + 1);
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        return base + "(" + n + ")" + ext;
    }

    private static String ext(String name) {
        int d = name.lastIndexOf('.');
        return d > 0 && d < name.length() - 1 ? name.substring(d + 1).toLowerCase() : "";
    }

    private static String q(String s) {
        if (s == null) return "null";
        StringBuilder b = new StringBuilder("\"");
        for (char ch : s.toCharArray()) {
            switch (ch) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (ch < 0x20) b.append(String.format("\\u%04x", (int) ch));
                    else b.append(ch);
            }
        }
        return b.append('"').toString();
    }

    private static String join(List<String> xs) {
        StringBuilder b = new StringBuilder();
        for (String x : xs) {
            if (b.length() > 0) b.append(',');
            b.append(x);
        }
        return b.toString();
    }
}
