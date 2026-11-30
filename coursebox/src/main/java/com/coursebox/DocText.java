package com.coursebox;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 从常见学习文件里抽一段纯文本，供归类判断用。
 * docx / pptx 本质是 zip + XML，纯 JDK 就能读，不引第三方库；
 * 抽不到（PDF、图片、加密包）就返回空串，交给文件名规则兜底，绝不抛异常。
 */
public class DocText {

    /** 单个文件最多读这么多，防止几百页的讲义把内存吃光 */
    private static final int MAX = 512 * 1024;

    public static String of(InputStream in, String name) {
        String n = name == null ? "" : name.toLowerCase();
        try {
            if (n.endsWith(".docx")) return zipXml(in, "word/document.xml");
            if (n.endsWith(".pptx")) return zipSlides(in);
            if (n.endsWith(".txt") || n.endsWith(".md") || n.endsWith(".csv")) return read(in);
            if (n.endsWith(".html") || n.endsWith(".htm")) return strip(read(in));
        } catch (Throwable ignored) {
            // 文件损坏/加密/格式怪，都当没抽到
        }
        return "";
    }

    private static String zipXml(InputStream in, String target) throws Exception {
        ZipInputStream z = new ZipInputStream(in);
        ZipEntry e;
        while ((e = z.getNextEntry()) != null) {
            if (target.equals(e.getName())) {
                String s = strip(read(z));
                z.close();
                return s;
            }
        }
        z.close();
        return "";
    }

    private static String zipSlides(InputStream in) throws Exception {
        ZipInputStream z = new ZipInputStream(in);
        StringBuilder all = new StringBuilder();
        ZipEntry e;
        while ((e = z.getNextEntry()) != null) {
            String n = e.getName();
            if (n.startsWith("ppt/slides/slide") && n.endsWith(".xml")) {
                String s = strip(read(z));
                if (s.length() > 0) {
                    if (all.length() > 0) all.append(' ');
                    all.append(s);
                }
                if (all.length() > MAX) break;
            }
        }
        z.close();
        return all.toString();
    }

    private static String read(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16 * 1024];
        int r, total = 0;
        while ((r = in.read(buf)) > 0) {
            out.write(buf, 0, r);
            total += r;
            if (total >= MAX) break;
        }
        in.close();
        return out.toString("UTF-8");
    }

    /** 去 XML/HTML 标签并反转义，留下可读的字 */
    private static String strip(String s) {
        if (s == null) return "";
        String t = s.replaceAll("<[^>]{0,400}>", " ");
        t = t.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
             .replace("&quot;", "\"").replace("&apos;", "'").replace("&nbsp;", " ");
        return t.replaceAll("\\s+", " ").trim();
    }
}
