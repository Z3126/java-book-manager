package com.github.z3126.library.api;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ReaderApiIntegrationTest extends ApiTestSupport {

    private static final String[] PROGRESS_FIELDS = {"ebookId", "location", "percentage", "updatedAt"};
    private static final String[] NOTE_FIELDS = {"id", "ebookId", "excerpt", "comment", "location", "percentage", "createdAt"};

    private Map<String, Object> progress(String location, Object percentage) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("location", location);
        body.put("percentage", percentage);
        return body;
    }

    private Map<String, Object> note(String ebookId, String excerpt, String comment, String location, Object percentage) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ebookId", ebookId);
        body.put("excerpt", excerpt);
        body.put("comment", comment);
        body.put("location", location);
        body.put("percentage", percentage);
        return body;
    }

    private void assertEbookMetadata(JsonNode node, String id, String title, String originalTitle, String author,
                                     String originalAuthor, String category, String palette, String monogram,
                                     String filename, int chapters, int published) {
        assertThat(node.path("id").asText()).isEqualTo(id);
        assertThat(node.path("title").asText()).isEqualTo(title);
        assertThat(node.path("originalTitle").asText()).isEqualTo(originalTitle);
        assertThat(node.path("author").asText()).isEqualTo(author);
        assertThat(node.path("originalAuthor").asText()).isEqualTo(originalAuthor);
        assertThat(node.path("published").asInt()).isEqualTo(published);
        assertThat(node.path("category").asText()).isEqualTo(category);
        assertThat(node.path("language").asText()).isEqualTo("English");
        assertThat(node.path("palette").asText()).isEqualTo(palette);
        assertThat(node.path("monogram").asText()).isEqualTo(monogram);
        assertThat(node.path("chapters").asInt()).isEqualTo(chapters);
        assertThat(node.path("epochs").asInt()).isEqualTo(chapters);
        assertThat(node.path("filename").asText()).isEqualTo(filename);
        assertThat(node.path("file").asText()).isEqualTo("assets/ebooks/" + filename);
        assertThat(node.path("blurb").asText()).isNotBlank();
        assertThat(node.path("sourceUrl").asText()).startsWith("https://www.gutenberg.org/");
        assertThat(node.path("license").asText()).isNotBlank();
        assertThat(node.path("progress").isNull()).isTrue();
    }

    @Test
    void publicEbooksExposeTheThreeCatalogEntriesWithoutAuthentication() {
        Response response = get("/api/ebooks", null);
        assertThat(response.status()).as(response.body()).isEqualTo(200);
        JsonNode list = json(response);
        assertThat(list.isArray()).isTrue();
        assertThat(list).hasSize(3);

        List<String> ids = new ArrayList<>();
        list.forEach(node -> ids.add(node.path("id").asText()));
        assertThat(ids).containsExactly("alice", "pride-prejudice", "sherlock-holmes");

        assertEbookMetadata(list.get(0), "alice", "爱丽丝漫游奇境", "Alice's Adventures in Wonderland",
                "刘易斯·卡罗尔", "Lewis Carroll", "幻想文学", "mustard", "爱", "alice.epub", 12, 1865);
        assertEbookMetadata(list.get(1), "pride-prejudice", "傲慢与偏见", "Pride and Prejudice",
                "简·奥斯汀", "Jane Austen", "情感小说", "tomato", "傲", "pride-prejudice.epub", 61, 1813);
        assertEbookMetadata(list.get(2), "sherlock-holmes", "福尔摩斯冒险史", "The Adventures of Sherlock Holmes",
                "阿瑟·柯南·道尔", "Arthur Conan Doyle", "推理小说", "blue", "侦", "sherlock-holmes.epub", 12, 1892);

        for (JsonNode node : list) {
            assertThat(node.has("content")).as("不返回版权正文").isFalse();
            assertThat(node.has("text")).isFalse();
        }

        Response withBadToken = get("/api/ebooks", "garbage-token");
        assertThat(withBadToken.status()).as("无效 token 访问公开目录仍为匿名 200").isEqualTo(200);
        assertThat(json(withBadToken)).isEqualTo(list);
    }

    @Test
    void ebooksCarryOnlyTheRequestingUsersProgressWhenAuthenticated() {
        Registration user = registerFresh();
        Map<String, Object> request = progress("epubcfi(/6/4[alice-01]!/4/2/2/1:0)", 18.5);
        Response saved = put("/api/reader/progress/alice", user.token(), request);
        assertThat(saved.status()).as(saved.body()).isEqualTo(200);

        for (JsonNode node : json(get("/api/ebooks", null))) {
            assertThat(node.path("progress").isNull()).as("匿名请求不泄露任何进度").isTrue();
        }

        JsonNode list = json(get("/api/ebooks", user.token()));
        assertThat(list).hasSize(3);
        assertThat(list.get(0).path("id").asText()).isEqualTo("alice");
        assertThat(list.get(0).path("progress").isObject()).isTrue();
        assertThat(list.get(0).path("progress")).isEqualTo(json(saved));
        assertThat(list.get(1).path("progress").isNull()).isTrue();
        assertThat(list.get(2).path("progress").isNull()).isTrue();

        Registration other = registerFresh();
        for (JsonNode node : json(get("/api/ebooks", other.token()))) {
            assertThat(node.path("progress").isNull()).as("其他用户看不到本人的进度").isTrue();
        }
        for (JsonNode node : json(get("/api/ebooks", null))) {
            assertThat(node.path("progress").isNull()).isTrue();
        }
    }

    @Test
    void progressUpsertKeepsOnlyTheLatestLocationPerUserAndBook() throws Exception {
        Registration user = registerFresh();
        assertThat(json(get("/api/reader/progress", user.token()))).isEmpty();

        long before = System.currentTimeMillis();
        Response first = put("/api/reader/progress/alice", user.token(),
                progress("epubcfi(/6/4[alice-01]!/4/2/2/1:0)", 12.5));
        long after = System.currentTimeMillis();
        assertThat(first.status()).as(first.body()).isEqualTo(200);
        JsonNode firstProgress = json(first);
        assertExactFields(firstProgress, PROGRESS_FIELDS);
        assertThat(firstProgress.path("ebookId").asText()).isEqualTo("alice");
        assertThat(firstProgress.path("location").asText()).isEqualTo("epubcfi(/6/4[alice-01]!/4/2/2/1:0)");
        assertThat(firstProgress.path("percentage").isNumber()).isTrue();
        assertThat(firstProgress.path("percentage").decimalValue()).isEqualByComparingTo("12.50");
        assertThat(firstProgress.path("updatedAt").isNumber()).isTrue();
        assertThat(firstProgress.path("updatedAt").asLong()).isBetween(before, after);
        long firstUpdatedAt = firstProgress.path("updatedAt").asLong();

        Thread.sleep(5);
        Response second = put("/api/reader/progress/alice", user.token(),
                progress("epubcfi(/6/4[alice-02]!/4/2/2/3:12)", 37.25));
        assertThat(second.status()).as(second.body()).isEqualTo(200);
        JsonNode secondProgress = json(second);
        assertThat(secondProgress.path("ebookId").asText()).isEqualTo("alice");
        assertThat(secondProgress.path("location").asText()).isEqualTo("epubcfi(/6/4[alice-02]!/4/2/2/3:12)");
        assertThat(secondProgress.path("percentage").decimalValue()).isEqualByComparingTo("37.25");
        assertThat(secondProgress.path("updatedAt").asLong()).isGreaterThanOrEqualTo(firstUpdatedAt);

        JsonNode list = json(get("/api/reader/progress", user.token()));
        assertThat(list).hasSize(1);
        assertThat(list.get(0)).isEqualTo(secondProgress);

        // 第二本书只带 percentage：location 省略归一为 ""
        Response third = put("/api/reader/progress/pride-prejudice", user.token(), Map.of("percentage", 0));
        assertThat(third.status()).as(third.body()).isEqualTo(200);
        JsonNode thirdProgress = json(third);
        assertExactFields(thirdProgress, PROGRESS_FIELDS);
        assertThat(thirdProgress.path("ebookId").asText()).isEqualTo("pride-prejudice");
        assertThat(thirdProgress.path("location").asText()).isEmpty();
        assertThat(thirdProgress.path("percentage").decimalValue()).isEqualByComparingTo("0.00");

        JsonNode twoBooks = json(get("/api/reader/progress", user.token()));
        assertThat(twoBooks).hasSize(2);
        assertThat(twoBooks.get(0).path("ebookId").asText()).isEqualTo("alice");
        assertThat(twoBooks.get(0)).isEqualTo(secondProgress);
        assertThat(twoBooks.get(1).path("ebookId").asText()).isEqualTo("pride-prejudice");
        assertThat(twoBooks.get(1)).isEqualTo(thirdProgress);

        // 100% 与重复 upsert 仍只保留一行
        Response finished = put("/api/reader/progress/alice", user.token(),
                progress("epubcfi(/6/4[alice-14]!/4/2/2/1:0)", 100));
        assertThat(finished.status()).as(finished.body()).isEqualTo(200);
        assertThat(json(finished).path("percentage").decimalValue()).isEqualByComparingTo("100.00");
        assertThat(json(get("/api/reader/progress", user.token()))).hasSize(2);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM reading_progress WHERE user_id = ?", Integer.class, user.userId()))
                .isEqualTo(2);

        // 其他用户从空进度开始，同书进度互不影响
        Registration other = registerFresh();
        assertThat(json(get("/api/reader/progress", other.token()))).isEmpty();
        Response otherSaved = put("/api/reader/progress/alice", other.token(), progress("other-location", 1));
        assertThat(otherSaved.status()).isEqualTo(200);
        assertThat(json(get("/api/reader/progress", other.token()))).hasSize(1);
        JsonNode mine = json(get("/api/reader/progress", user.token()));
        assertThat(mine.get(0).path("location").asText()).isEqualTo("epubcfi(/6/4[alice-14]!/4/2/2/1:0)");
        assertThat(mine.get(0).path("percentage").decimalValue()).isEqualByComparingTo("100.00");
    }

    @Test
    void progressRejectsUnknownBookAndOutOfRangeOrOversizedValues() {
        Registration user = registerFresh();
        assertError(put("/api/reader/progress/not-a-book", user.token(), progress("", 10)), 404);
        assertFieldError(put("/api/reader/progress/alice", user.token(), progress("loc", -0.01)), "percentage");
        assertFieldError(put("/api/reader/progress/alice", user.token(), progress("loc", 100.01)), "percentage");
        Map<String, Object> missingPercentage = new LinkedHashMap<>();
        missingPercentage.put("location", "loc");
        assertFieldError(put("/api/reader/progress/alice", user.token(), missingPercentage), "percentage");
        assertFieldError(put("/api/reader/progress/alice", user.token(), progress("x".repeat(256), 20)), "location");
        Map<String, Object> extra = progress("loc", 20);
        extra.put("lastReadAt", 123);
        assertError(put("/api/reader/progress/alice", user.token(), extra), 400);

        assertThat(json(get("/api/reader/progress", user.token()))).as("所有非法请求都不应入库").isEmpty();

        Response nullLocation = put("/api/reader/progress/alice", user.token(), progress(null, 100));
        assertThat(nullLocation.status()).as(nullLocation.body()).isEqualTo(200);
        assertThat(json(nullLocation).path("location").asText()).isEmpty();
        assertThat(json(nullLocation).path("percentage").decimalValue()).isEqualByComparingTo("100.00");

        Response maxLocation = put("/api/reader/progress/alice", user.token(), progress("y".repeat(255), 0));
        assertThat(maxLocation.status()).as(maxLocation.body()).isEqualTo(200);
        assertThat(json(maxLocation).path("location").asText()).hasSize(255);
        assertThat(json(maxLocation).path("percentage").decimalValue()).isEqualByComparingTo("0.00");
        assertThat(json(get("/api/reader/progress", user.token()))).hasSize(1);
    }

    @Test
    void notesCrudPersistsContractFieldsAndListsOnlyCurrentUserNewestFirst() {
        Registration user = registerFresh();
        String token = user.token();
        assertThat(json(get("/api/reader/notes", token))).isEmpty();

        long before = System.currentTimeMillis();
        Map<String, Object> firstBody = note("alice", "  “What a curious feeling!”  ", "  开头的感叹  ",
                "epubcfi(/6/4[alice-01]!/4/2/2/1:0,/1:0,/1:20)", 8.25);
        Response created1 = post("/api/reader/notes", token, firstBody);
        long after = System.currentTimeMillis();
        assertThat(created1.status()).as(created1.body()).isEqualTo(201);
        JsonNode note1 = json(created1);
        assertExactFields(note1, NOTE_FIELDS);
        long note1Id = note1.path("id").asLong();
        assertThat(note1.path("id").isNumber()).isTrue();
        assertThat(note1Id).isPositive();
        assertThat(note1.path("ebookId").asText()).isEqualTo("alice");
        assertThat(note1.path("excerpt").asText()).isEqualTo("“What a curious feeling!”");
        assertThat(note1.path("comment").asText()).isEqualTo("开头的感叹");
        assertThat(note1.path("location").asText()).isEqualTo("epubcfi(/6/4[alice-01]!/4/2/2/1:0,/1:0,/1:20)");
        assertThat(note1.path("percentage").decimalValue()).isEqualByComparingTo("8.25");
        assertThat(note1.path("createdAt").isNumber()).isTrue();
        assertThat(note1.path("createdAt").asLong()).isBetween(before, after);

        // 最小请求体：comment/location 默认 ""，percentage 默认 0
        Response created2 = post("/api/reader/notes", token, Map.of("ebookId", "alice", "excerpt", "第二段摘录"));
        assertThat(created2.status()).as(created2.body()).isEqualTo(201);
        JsonNode note2 = json(created2);
        long note2Id = note2.path("id").asLong();
        assertThat(note2.path("ebookId").asText()).isEqualTo("alice");
        assertThat(note2.path("excerpt").asText()).isEqualTo("第二段摘录");
        assertThat(note2.path("comment").asText()).isEmpty();
        assertThat(note2.path("location").asText()).isEmpty();
        assertThat(note2.path("percentage").decimalValue()).isEqualByComparingTo("0");
        assertThat(note2.path("createdAt").isNumber()).isTrue();
        assertThat(note2Id).isNotEqualTo(note1Id);

        Response created3 = post("/api/reader/notes", token,
                note("pride-prejudice", "It is a truth universally acknowledged", "", "", 100));
        assertThat(created3.status()).as(created3.body()).isEqualTo(201);
        JsonNode note3 = json(created3);
        long note3Id = note3.path("id").asLong();

        JsonNode list = json(get("/api/reader/notes", token));
        assertThat(list).hasSize(3);
        assertThat(list.get(0)).isEqualTo(note3);
        assertThat(list.get(1)).isEqualTo(note2);
        assertThat(list.get(2)).isEqualTo(note1);

        JsonNode aliceNotes = json(get("/api/reader/notes?ebookId=alice", token));
        assertThat(aliceNotes).hasSize(2);
        assertThat(aliceNotes.get(0)).isEqualTo(note2);
        assertThat(aliceNotes.get(1)).isEqualTo(note1);

        // 只改 comment：其他字段与 createdAt 不变
        Response updatedResponse = put("/api/reader/notes/" + note1Id, token, Map.of("comment", "修改后的批注"));
        assertThat(updatedResponse.status()).as(updatedResponse.body()).isEqualTo(200);
        JsonNode updated = json(updatedResponse);
        assertExactFields(updated, NOTE_FIELDS);
        assertThat(updated.path("id").asLong()).isEqualTo(note1Id);
        assertThat(updated.path("ebookId").asText()).isEqualTo("alice");
        assertThat(updated.path("comment").asText()).isEqualTo("修改后的批注");
        assertThat(updated.path("excerpt").asText()).isEqualTo(note1.path("excerpt").asText());
        assertThat(updated.path("location").asText()).isEqualTo(note1.path("location").asText());
        assertThat(updated.path("percentage").decimalValue()).isEqualByComparingTo("8.25");
        assertThat(updated.path("createdAt").asLong()).isEqualTo(note1.path("createdAt").asLong());

        Map<String, Object> all = new LinkedHashMap<>();
        all.put("excerpt", "  新的摘录  ");
        all.put("comment", "新的批注");
        all.put("location", "epubcfi(/6/4[alice-02]!/4/2/2/3:5)");
        all.put("percentage", 55.5);
        JsonNode allUpdated = json(put("/api/reader/notes/" + note1Id, token, all));
        assertThat(allUpdated.path("id").asLong()).isEqualTo(note1Id);
        assertThat(allUpdated.path("ebookId").asText()).isEqualTo("alice");
        assertThat(allUpdated.path("excerpt").asText()).isEqualTo("新的摘录");
        assertThat(allUpdated.path("comment").asText()).isEqualTo("新的批注");
        assertThat(allUpdated.path("location").asText()).isEqualTo("epubcfi(/6/4[alice-02]!/4/2/2/3:5)");
        assertThat(allUpdated.path("percentage").decimalValue()).isEqualByComparingTo("55.50");
        assertThat(allUpdated.path("createdAt").asLong()).isEqualTo(note1.path("createdAt").asLong());

        Map<String, Object> clearing = new LinkedHashMap<>();
        clearing.put("comment", null);
        clearing.put("location", null);
        JsonNode cleared = json(put("/api/reader/notes/" + note1Id, token, clearing));
        assertThat(cleared.path("comment").asText()).isEmpty();
        assertThat(cleared.path("location").asText()).isEmpty();
        assertThat(cleared.path("excerpt").asText()).isEqualTo("新的摘录");
        assertThat(cleared.path("percentage").decimalValue()).isEqualByComparingTo("55.50");
        assertThat(json(put("/api/reader/notes/" + note1Id, token, Map.of()))).as("{} 应原样返回").isEqualTo(cleared);

        JsonNode reloaded = json(get("/api/reader/notes?ebookId=alice", token));
        assertThat(reloaded).hasSize(2);
        assertThat(findById(reloaded, note1Id)).isEqualTo(cleared);
        assertThat(findById(reloaded, note2Id)).isEqualTo(note2);

        Response deleted = delete("/api/reader/notes/" + note2Id, token);
        assertThat(deleted.status()).isEqualTo(204);
        assertThat(deleted.body()).isEmpty();
        JsonNode afterDelete = json(get("/api/reader/notes", token));
        assertThat(afterDelete).hasSize(2);
        assertThat(afterDelete.get(0).path("id").asLong()).isEqualTo(note3Id);
        assertThat(afterDelete.get(1).path("id").asLong()).isEqualTo(note1Id);
        assertError(delete("/api/reader/notes/" + note2Id, token), 404);
        assertError(put("/api/reader/notes/" + note2Id, token, Map.of("comment", "x")), 404);

        assertFieldError(get("/api/reader/notes?ebookId=not-a-book", token), "ebookId");
    }

    @Test
    void notesValidateRequiredFieldsLengthsReferencesAndUnknownProperties() {
        Registration user = registerFresh();
        String token = user.token();
        assertFieldError(post("/api/reader/notes", token, Map.of("excerpt", "缺电子书")), "ebookId");
        assertFieldError(post("/api/reader/notes", token, note("not-a-book", "摘录", "", "", 0)), "ebookId");
        assertFieldError(post("/api/reader/notes", token, Map.of("ebookId", "alice")), "excerpt");
        assertFieldError(post("/api/reader/notes", token, note("alice", "   ", "", "", 0)), "excerpt");
        assertFieldError(post("/api/reader/notes", token, note("alice", "摘".repeat(1001), "", "", 0)), "excerpt");
        assertFieldError(post("/api/reader/notes", token, note("alice", "摘录", "注".repeat(501), "", 0)), "comment");
        assertFieldError(post("/api/reader/notes", token, note("alice", "摘录", "", "l".repeat(256), 0)), "location");
        assertFieldError(post("/api/reader/notes", token, note("alice", "摘录", "", "", -0.01)), "percentage");
        assertFieldError(post("/api/reader/notes", token, note("alice", "摘录", "", "", 100.01)), "percentage");

        Map<String, Object> extra = note("alice", "摘录", "", "", 0);
        extra.put("chapterTitle", "第一章");
        assertError(post("/api/reader/notes", token, extra), 400);
        Map<String, Object> legacyField = note("alice", "摘录", "", "", 0);
        legacyField.put("note", "旧字段名");
        assertError(post("/api/reader/notes", token, legacyField), 400);
        Map<String, Object> badType = note("alice", "摘录", "", "", 0);
        badType.put("excerpt", 12345);
        assertError(post("/api/reader/notes", token, badType), 400);

        assertThat(json(get("/api/reader/notes", token))).as("所有非法请求都不应入库").isEmpty();

        Response max = post("/api/reader/notes", token,
                note("alice", "摘".repeat(1000), "注".repeat(500), "l".repeat(255), 100));
        assertThat(max.status()).as(max.body()).isEqualTo(201);
        JsonNode maxNote = json(max);
        assertThat(maxNote.path("excerpt").asText()).hasSize(1000);
        assertThat(maxNote.path("comment").asText()).hasSize(500);
        assertThat(maxNote.path("location").asText()).hasSize(255);
        assertThat(maxNote.path("percentage").decimalValue()).isEqualByComparingTo("100.00");
        long id = maxNote.path("id").asLong();

        Response emptyOptional = post("/api/reader/notes", token,
                note("sherlock-holmes", "A Scandal in Bohemia", "", "", null));
        assertThat(emptyOptional.status()).as(emptyOptional.body()).isEqualTo(201);
        assertThat(json(emptyOptional).path("percentage").decimalValue()).isEqualByComparingTo("0");
        assertThat(json(emptyOptional).path("comment").asText()).isEmpty();

        assertFieldError(put("/api/reader/notes/" + id, token, Map.of("excerpt", "   ")), "excerpt");
        assertFieldError(put("/api/reader/notes/" + id, token, Map.of("excerpt", "摘".repeat(1001))), "excerpt");
        assertFieldError(put("/api/reader/notes/" + id, token, Map.of("comment", "注".repeat(501))), "comment");
        assertFieldError(put("/api/reader/notes/" + id, token, Map.of("location", "l".repeat(256))), "location");
        assertFieldError(put("/api/reader/notes/" + id, token, Map.of("percentage", -1)), "percentage");
        assertFieldError(put("/api/reader/notes/" + id, token, Map.of("percentage", 101)), "percentage");
        assertFieldError(put("/api/reader/notes/" + id, token, mapWith("percentage", null)), "percentage");
        assertFieldError(put("/api/reader/notes/" + id, token, mapWith("excerpt", null)), "excerpt");
        assertError(put("/api/reader/notes/" + id, token, Map.of("ebookId", "pride-prejudice")), 400);
        assertError(put("/api/reader/notes/" + id, token, Map.of("createdAt", 1)), 400);
        assertError(put("/api/reader/notes/" + id, token, Map.of("id", 99)), 400);

        JsonNode notesAfter = json(get("/api/reader/notes", token));
        assertThat(notesAfter).hasSize(2);
        assertThat(findById(notesAfter, id)).as("失败的更新不得改动原记录").isEqualTo(maxNote);
    }

    @Test
    void readerProgressAndNotesAreIsolatedPerUser() {
        Registration alice = registerFresh();
        Registration bob = registerFresh();
        JsonNode aliceProgress = json(put("/api/reader/progress/alice", alice.token(), progress("alice-location", 30)));
        Response createdNote = post("/api/reader/notes", alice.token(),
                note("alice", "爱丽丝的摘录", "爱丽丝的批注", "cfi-alice", 30));
        assertThat(createdNote.status()).as(createdNote.body()).isEqualTo(201);
        JsonNode aliceNote = json(createdNote);
        long aliceNoteId = aliceNote.path("id").asLong();

        assertThat(json(get("/api/reader/progress", bob.token()))).isEmpty();
        assertThat(json(get("/api/reader/notes", bob.token()))).isEmpty();
        assertThat(json(get("/api/reader/notes?ebookId=alice", bob.token()))).isEmpty();

        assertError(put("/api/reader/notes/" + aliceNoteId, bob.token(), Map.of("comment", "越权修改")), 404);
        assertError(delete("/api/reader/notes/" + aliceNoteId, bob.token()), 404);

        JsonNode bobProgress = json(put("/api/reader/progress/alice", bob.token(), progress("bob-location", 70)));
        assertThat(bobProgress.path("location").asText()).isEqualTo("bob-location");
        JsonNode bobNote = json(post("/api/reader/notes", bob.token(),
                note("alice", "鲍勃的摘录", "鲍勃的批注", "cfi-bob", 70)));
        assertThat(bobNote.path("id").asLong()).isNotEqualTo(aliceNoteId);

        JsonNode aliceProgressList = json(get("/api/reader/progress", alice.token()));
        assertThat(aliceProgressList).hasSize(1);
        assertThat(aliceProgressList.get(0)).isEqualTo(aliceProgress);
        JsonNode aliceNotesList = json(get("/api/reader/notes", alice.token()));
        assertThat(aliceNotesList).hasSize(1);
        assertThat(aliceNotesList.get(0)).isEqualTo(aliceNote);

        JsonNode bobProgressList = json(get("/api/reader/progress", bob.token()));
        assertThat(bobProgressList).hasSize(1);
        assertThat(bobProgressList.get(0)).isEqualTo(bobProgress);
        JsonNode bobNotesList = json(get("/api/reader/notes", bob.token()));
        assertThat(bobNotesList).hasSize(1);
        assertThat(bobNotesList.get(0)).isEqualTo(bobNote);

        JsonNode aliceEbooks = json(get("/api/ebooks", alice.token()));
        assertThat(aliceEbooks.get(0).path("progress").path("location").asText()).isEqualTo("alice-location");
        JsonNode bobEbooks = json(get("/api/ebooks", bob.token()));
        assertThat(bobEbooks.get(0).path("progress").path("location").asText()).isEqualTo("bob-location");

        assertError(get("/api/reader/progress", null), 401);
        assertError(get("/api/reader/notes", null), 401);
        assertError(put("/api/reader/progress/alice", null, progress("x", 1)), 401);
        assertError(post("/api/reader/notes", null, note("alice", "匿名", "", "", 0)), 401);
        assertError(delete("/api/reader/notes/" + aliceNoteId, null), 401);
        assertThat(json(get("/api/reader/notes", alice.token()))).hasSize(1);
    }
}
