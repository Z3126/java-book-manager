package com.github.z3126.library.service;

import com.github.z3126.library.dto.EbookDtos.EbookView;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * 内置公开电子书目录：只保存元数据（标题、作者、封面配色、章节数、公版来源链接等），
 * 不保存也不提供任何版权正文。对应的 EPUB 文件由前端静态资源目录提供。
 */
@Component
public class EbookCatalog {

    private final List<EbookView> ebooks = List.of(
            new EbookView(
                    "alice",
                    "爱丽丝漫游奇境",
                    "Alice's Adventures in Wonderland",
                    "刘易斯·卡罗尔",
                    "Lewis Carroll",
                    1865,
                    "幻想文学",
                    "English",
                    "mustard",
                    "爱",
                    12,
                    12,
                    "alice.epub",
                    "assets/ebooks/alice.epub",
                    "https://www.gutenberg.org/ebooks/11",
                    "公版作品（Public Domain）",
                    "掉进兔子洞的女孩，遇见了一群会说话、会争论、也会打牌的奇妙居民。每一次变大都让世界重新变得陌生。",
                    null),
            new EbookView(
                    "pride-prejudice",
                    "傲慢与偏见",
                    "Pride and Prejudice",
                    "简·奥斯汀",
                    "Jane Austen",
                    1813,
                    "情感小说",
                    "English",
                    "tomato",
                    "傲",
                    61,
                    61,
                    "pride-prejudice.epub",
                    "assets/ebooks/pride-prejudice.epub",
                    "https://www.gutenberg.org/ebooks/1342",
                    "公版作品（Public Domain）",
                    "班纳特家的五个女儿、一场乡间舞会，以及两个起初互相看不顺眼的人。体面与真心之间，隔着不止一句开场白。",
                    null),
            new EbookView(
                    "sherlock-holmes",
                    "福尔摩斯冒险史",
                    "The Adventures of Sherlock Holmes",
                    "阿瑟·柯南·道尔",
                    "Arthur Conan Doyle",
                    1892,
                    "推理小说",
                    "English",
                    "blue",
                    "侦",
                    12,
                    12,
                    "sherlock-holmes.epub",
                    "assets/ebooks/sherlock-holmes.epub",
                    "https://www.gutenberg.org/ebooks/1661",
                    "公版作品（Public Domain）",
                    "贝克街 221B 的短篇案件集：红发会、斑点带子、波希米亚丑闻……福尔摩斯与华生登场的第一部短篇集。",
                    null));

    public List<EbookView> list() {
        return ebooks;
    }

    public Optional<EbookView> find(String ebookId) {
        if (ebookId == null) {
            return Optional.empty();
        }
        return ebooks.stream().filter(e -> e.id().equals(ebookId)).findFirst();
    }

    public boolean exists(String ebookId) {
        return find(ebookId).isPresent();
    }
}
