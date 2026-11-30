package com.coursebox;

import android.content.Context;
import android.net.Uri;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 整库备份：index.json + box/ 全量打成一个 zip。
 * 匣内文件在 filesDir 私有目录，手机文件管理器进不去，所以副本必须 App 自己写出去。
 */
public class Backup {

    private final Context ctx;

    public Backup(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    public static String suggestedName() {
        return "课匣-" + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date()) + ".zip";
    }

    /** 把整库写进给定位置（系统保存框给的 uri），返回打进包的文件数。 */
    public int writeTo(Uri dst) throws Exception {
        File idx = indexFile();
        ZipOutputStream z = new ZipOutputStream(ctx.getContentResolver().openOutputStream(dst));
        int n = 0;
        try {
            if (idx.exists()) {
                z.putNextEntry(new ZipEntry("index.json"));
                InputStream in = new FileInputStream(idx);
                pump(in, z);
                in.close();
                z.closeEntry();
            }
            n += addDir(z, boxDir(), "box");
        } finally {
            z.close();
        }
        return n;
    }

    private int addDir(ZipOutputStream z, File dir, String rel) throws Exception {
        File[] kids = dir.listFiles();
        if (kids == null) return 0;
        int n = 0;
        for (File f : kids) {
            if (f.isDirectory()) {
                n += addDir(z, f, rel + "/" + f.getName());
            } else {
                z.putNextEntry(new ZipEntry(rel + "/" + f.getName()));
                InputStream in = new FileInputStream(f);
                pump(in, z);
                in.close();
                z.closeEntry();
                n++;
            }
        }
        return n;
    }

    /**
     * 从备份包还原。先整包解进 cacheDir，校验过再替换：
     * 包本身有问题时现有数据一个字节都不动；替换中断时旧数据留在 box.prev / index.prev.json。
     */
    public int restoreFrom(Uri src) throws Exception {
        InputStream raw = ctx.getContentResolver().openInputStream(src);
        if (raw == null) throw new Exception("读不到那个备份包");
        File tmp = new File(ctx.getCacheDir(), "restore");
        wipe(tmp);
        if (!tmp.mkdirs()) throw new Exception("建临时目录失败，现有数据没动");

        int n = 0;
        boolean hasIndex = false;
        ZipInputStream zin = new ZipInputStream(raw);
        try {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                String en = e.getName();
                if (en.contains("..") || en.startsWith("/")) {
                    throw new Exception("备份包里有非法路径，现有数据没动");
                }
                boolean keep = en.equals("index.json") || en.startsWith("box/");
                if (e.isDirectory() || !keep) {
                    zin.closeEntry();
                    continue;
                }
                File out = new File(tmp, en);
                out.getParentFile().mkdirs();
                FileOutputStream fos = new FileOutputStream(out);
                pump(zin, fos);
                fos.close();
                zin.closeEntry();
                if (en.equals("index.json")) hasIndex = true; else n++;
            }
        } finally {
            zin.close();
        }
        if (!hasIndex) {
            wipe(tmp);
            throw new Exception("备份包里没有索引，现有数据没动");
        }

        File idx = indexFile(), box = boxDir();
        File oldIdx = new File(ctx.getFilesDir(), "index.prev.json");
        File oldBox = new File(ctx.getFilesDir(), "box.prev");
        wipe(oldBox);
        oldIdx.delete();
        if (idx.exists() && !idx.renameTo(oldIdx)) {
            wipe(tmp);
            throw new Exception("索引正被占用，现有数据没动");
        }
        if (box.exists() && !box.renameTo(oldBox)) {
            idx.delete();
            oldIdx.renameTo(idx);
            wipe(tmp);
            throw new Exception("匣子目录正被占用，现有数据没动");
        }
        boolean boxOk = !new File(tmp, "box").exists() || new File(tmp, "box").renameTo(box);
        boolean idxOk = new File(tmp, "index.json").renameTo(idx);
        if (!boxOk || !idxOk) {
            // 让旧数据回到原位；万一挪不回去，它们还在 box.prev / index.prev.json 里
            idx.delete();
            box.delete();
            oldIdx.renameTo(idx);
            oldBox.renameTo(box);
            throw new Exception("写到一半失败，旧数据在 box.prev / index.prev.json");
        }
        wipe(oldBox);
        oldIdx.delete();
        wipe(tmp);
        return n;
    }

    private File indexFile() {
        return new File(ctx.getFilesDir(), "index.json");
    }

    private File boxDir() {
        return new File(ctx.getFilesDir(), "box");
    }

    private static void pump(InputStream in, OutputStream out) throws Exception {
        byte[] buf = new byte[64 * 1024];
        int r;
        while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
    }

    private static void wipe(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) wipe(k);
        f.delete();
    }
}
