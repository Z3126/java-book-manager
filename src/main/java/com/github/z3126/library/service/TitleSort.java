package com.github.z3126.library.service;

import net.sourceforge.pinyin4j.PinyinHelper;
import net.sourceforge.pinyin4j.format.HanyuPinyinCaseType;
import net.sourceforge.pinyin4j.format.HanyuPinyinOutputFormat;
import net.sourceforge.pinyin4j.format.HanyuPinyinToneType;
import net.sourceforge.pinyin4j.format.HanyuPinyinVCharType;
import net.sourceforge.pinyin4j.format.exception.BadHanyuPinyinOutputFormatCombination;

import java.util.Locale;

/**
 * 中文书名排序键：把书名逐字转换为小写、无声调的拼音（非汉字字符保留原字符并转小写），
 * 写入 reader_books.title_sort 并在数据库层按该列排序，从而：
 * 1) 排序在 SQL 中完成（LIMIT/OFFSET 可下推），不必把整表读进内存再用 Collator 排；
 * 2) H2 与 MySQL/MariaDB 使用完全相同的排序口径，不依赖各数据库对中文的 collation 差异。
 * 多音字取 pinyin4j 给出的第一个读音；同音不同字的书名排序键相同，由加入时间倒序、id 兜底。
 */
public final class TitleSort {

    /** 与 reader_books.title_sort 列宽一致。 */
    public static final int MAX_KEY_LENGTH = 120;

    private TitleSort() {
    }

    public static String key(String title) {
        if (title == null) {
            return null;
        }
        HanyuPinyinOutputFormat format = new HanyuPinyinOutputFormat();
        format.setCaseType(HanyuPinyinCaseType.LOWERCASE);
        format.setToneType(HanyuPinyinToneType.WITHOUT_TONE);
        format.setVCharType(HanyuPinyinVCharType.WITH_V);
        StringBuilder key = new StringBuilder();
        for (int i = 0; i < title.length() && key.length() < MAX_KEY_LENGTH; i++) {
            char c = title.charAt(i);
            if (c < 128) {
                key.append(Character.toLowerCase(c));
                continue;
            }
            try {
                String[] syllables = PinyinHelper.toHanyuPinyinStringArray(c, format);
                if (syllables != null && syllables.length > 0 && syllables[0] != null) {
                    key.append(syllables[0].toLowerCase(Locale.ROOT));
                } else {
                    key.append(Character.toLowerCase(c));
                }
            } catch (BadHanyuPinyinOutputFormatCombination e) {
                // 当前输出格式固定合法，此分支仅作兜底：无法转拼音的字符保留原字符。
                key.append(Character.toLowerCase(c));
            }
        }
        return key.length() > MAX_KEY_LENGTH ? key.substring(0, MAX_KEY_LENGTH) : key.toString();
    }
}
