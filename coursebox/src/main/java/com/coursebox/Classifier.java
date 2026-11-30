package com.coursebox;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 猜这份文件该去哪。
 * 顺序：文件名/路径命中课程 → 读正文后按字符 bigram 打分 → 都给不出把握就进「待整理」。
 * 每次都带置信度和一句人话理由，低置信度的交给用户一键改。
 */
public class Classifier {

    /** 类型关键词 → 默认格子名 */
    private static final String[][] CAT_KEYS = {
        {"课件PPT", "ppt", "课件", "讲义", "第1章", "第2章", "第3章", "第4章", "第5章", "第6章", "第7章", "第8章", "第9章", "ch1", "ch2", "ch3", "ch4", "ch5", "ch6", "ch7", "ch8", "ch9"},
        {"实验报告", "实验", "报告", "lab", "report"},
        {"作业", "作业", "习题", "homework", "hw"},
        {"截图", "screenshot", "截图", "screen_shot", "mmexport", "img_", "wx_camera"},
        {"笔记", "笔记", "note", ".md", "总结", "复习"}
    };

    /** 置信度低于这个值，就当作「靠猜」，界面会单独标出来 */
    public static final float SURE = 0.45f;

    public static class Guess {
        public Models.Course course;
        public Models.Cat cat;
        /** true = 有把握（文件名命中或正文打分够高）；false = 靠猜 */
        public boolean matched;
        /** 0~1，越高越有把握 */
        public float confidence;
        /** 一句人话，说明为什么这么判 */
        public String why = "";
    }

    public static Guess guess(List<Models.Course> courses, String fileName, String parentPath, Models.Course inbox) {
        return guess(courses, fileName, parentPath, "", inbox);
    }

    /** @param content 从文件里抽出来的正文，没有就传 null/空 */
    public static Guess guess(List<Models.Course> courses, String fileName, String parentPath,
                              String content, Models.Course inbox) {
        Guess g = new Guess();
        String hay = (fileName + " " + parentPath).toLowerCase();

        // 第一层：文件名或路径里直接有课程名
        for (Models.Course c : courses) {
            if ("inbox".equals(c.id)) continue;
            String n = c.name.toLowerCase();
            String short2 = n.replace("大学", "");
            if (hay.contains(n) || (short2.length() >= 2 && hay.contains(short2))) {
                g.course = c;
                g.matched = true;
                g.confidence = 0.92f;
                g.why = "文件名或路径里有「" + c.name + "」";
                break;
            }
        }

        // 第二层：读正文，和每门课的语料（课程名 + 格子名 + 已归档文件名）比字面重合
        if (g.course == null && content != null && !content.trim().isEmpty()) {
            Set<String> text = tokens(fileName + " " + content);
            Models.Course best = null;
            float bestScore = 0;
            for (Models.Course c : courses) {
                if ("inbox".equals(c.id)) continue;
                float s = score(text, tokens(corpus(c)));
                if (s > bestScore) {
                    bestScore = s;
                    best = c;
                }
            }
            if (best != null && bestScore >= 0.10f) {
                g.course = best;
                g.confidence = Math.min(0.85f, bestScore * 1.9f);
                g.matched = g.confidence >= SURE;
                g.why = "正文里对上了「" + hit(text, tokens(corpus(best))) + "」";
            }
        }

        // 都不行：进待整理，如实说明是靠猜
        if (g.course == null) {
            g.course = inbox;
            g.matched = false;
            g.confidence = content == null || content.trim().isEmpty() ? 0.2f : 0.32f;
            g.why = content == null || content.trim().isEmpty() ? "没读到正文，只能看文件名" : "正文和现有课程都对不上";
        }

        g.cat = guessCat(g.course, fileName, parentPath);
        return g;
    }

    /** 在指定课程里猜格子：先按格子名匹配，再按关键词表匹配默认格子 */
    public static Models.Cat guessCat(Models.Course course, String fileName, String parentPath) {
        String hay = (fileName + " " + parentPath).toLowerCase();
        Models.Cat cat = null;
        for (Models.Cat c : course.cats) {
            String n = c.name.toLowerCase();
            if (n.length() >= 2 && hay.contains(n)) { cat = c; break; }
        }
        if (cat == null) {
            for (String[] row : CAT_KEYS) {
                String catName = row[0];
                boolean hit = false;
                for (int i = 1; i < row.length; i++) {
                    if (hay.contains(row[i])) { hit = true; break; }
                }
                if (hit) {
                    for (Models.Cat c : course.cats) {
                        if (c.name.equals(catName)) { cat = c; break; }
                    }
                    if (cat != null) break;
                }
            }
        }
        if (cat == null && !course.cats.isEmpty()) cat = course.cats.get(0);
        return cat;
    }

    /** 一门课的全部特征：课程名、格子名、已归档文件名（取最近的 40 个） */
    private static String corpus(Models.Course c) {
        StringBuilder b = new StringBuilder(c.name);
        for (Models.Cat cat : c.cats) {
            b.append(' ').append(cat.name);
            int n = 0;
            for (Models.Item it : cat.items) {
                if (n++ >= 40) break;
                b.append(' ').append(it.name);
            }
        }
        return b.toString();
    }

    /**
     * 中文按相邻两字切，英文数字按词切。
     * 不引分词库：bigram 对课程资料这种短文本够用，而且完全离线。
     */
    private static Set<String> tokens(String s) {
        Set<String> out = new LinkedHashSet<>();
        if (s == null) return out;
        String t = s.toLowerCase();
        StringBuilder cn = new StringBuilder();
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if (ch >= 0x4E00 && ch <= 0x9FFF) {
                cn.append(ch);
            } else {
                flush(cn, out);
            }
        }
        flush(cn, out);
        for (String w : t.split("[^a-z0-9]+")) {
            if (w.length() >= 3) out.add(w);
        }
        return out;
    }

    private static void flush(StringBuilder cn, Set<String> out) {
        if (cn.length() >= 2) {
            for (int i = 0; i + 1 < cn.length(); i++) out.add(cn.substring(i, i + 2));
        }
        cn.setLength(0);
    }

    /** 重合度：交集 / 较短集合，短文本不会因为语料大而被稀释 */
    private static float score(Set<String> text, Set<String> corpus) {
        if (text.isEmpty() || corpus.isEmpty()) return 0;
        int inter = 0;
        for (String x : text) if (corpus.contains(x)) inter++;
        return inter / (float) Math.max(1, Math.min(text.size(), 80));
    }

    private static String hit(Set<String> text, Set<String> corpus) {
        List<String> xs = new ArrayList<>();
        for (String x : text) {
            if (x.length() >= 2 && corpus.contains(x)) {
                xs.add(x);
                if (xs.size() >= 3) break;
            }
        }
        return String.join("、", xs);
    }
}
