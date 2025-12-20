package cs209a.finalproject_demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.*;

import java.io.File;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public class DataCollector {

    private static final int TARGET_THREADS = 1000;

    private static final int PAGE_SIZE = 100;

    private static final int QUESTION_ID_BATCH = 80;
    private static final int ANSWER_ID_BATCH = 100;

    private static final String API_VER = "2.3";
    private static final String SITE = "stackoverflow";
    private static final String FILTER_WITH_BODY = "withbody";

    private static final String API_KEY = "";

    private static final String TAGGED = "java;collections";
    private static final String QUESTIONS_SORT = "activity";
    private static final String QUESTIONS_ORDER = "desc";

    private static final String OUTPUT_FILE =
            "src/main/resources/data/java_collections_threads_with_answers_comments.json";

    private static final long DEFAULT_SLEEP_MS = 300; // avoid bursts
    private static final int MAX_RETRIES = 4;

    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT);

    public static void main(String[] args) throws Exception {

        ensureParentDirExists(OUTPUT_FILE);

        List<ObjectNode> questions = fetchQuestionsWithBody(TARGET_THREADS);

        Map<Long, ObjectNode> qidToQuestion = new HashMap<>();
        List<Long> questionIds = new ArrayList<>(questions.size());
        for (ObjectNode q : questions) {
            long qid = q.path("question_id").asLong(-1);
            if (qid > 0) {
                qidToQuestion.put(qid, q);
                questionIds.add(qid);
            }
        }

        System.out.println("\n== Phase 1 done: questions = " + questionIds.size() + " ==");

        Map<Long, List<ObjectNode>> qidToAnswers = fetchAnswersForQuestions(questionIds);

        List<Long> allAnswerIds = new ArrayList<>();
        for (Map.Entry<Long, List<ObjectNode>> e : qidToAnswers.entrySet()) {
            for (ObjectNode ans : e.getValue()) {
                long aid = ans.path("answer_id").asLong(-1);
                if (aid > 0) allAnswerIds.add(aid);
            }
        }

        System.out.println("\n== Phase 2 done: total answers = " + allAnswerIds.size() + " ==");

        Map<Long, List<ObjectNode>> qidToComments = fetchCommentsForQuestions(questionIds);
        System.out.println("\n== Phase 3 done: question comments groups = " + qidToComments.size() + " ==");

        Map<Long, List<ObjectNode>> aidToComments = fetchCommentsForAnswers(allAnswerIds);
        System.out.println("\n== Phase 4 done: answer comments groups = " + aidToComments.size() + " ==");

        ArrayNode threadsOut = MAPPER.createArrayNode();

        for (long qid : questionIds) {
            ObjectNode q = qidToQuestion.get(qid);
            if (q == null) continue;

            ArrayNode qCommentsArr = MAPPER.createArrayNode();
            List<ObjectNode> qComments = qidToComments.getOrDefault(qid, List.of());
            for (ObjectNode c : qComments) qCommentsArr.add(c);
            q.set("comments", qCommentsArr);

            ArrayNode answersArr = MAPPER.createArrayNode();
            List<ObjectNode> answers = qidToAnswers.getOrDefault(qid, List.of());
            for (ObjectNode ans : answers) {
                long aid = ans.path("answer_id").asLong(-1);

                ArrayNode aCommentsArr = MAPPER.createArrayNode();
                List<ObjectNode> aComments = aidToComments.getOrDefault(aid, List.of());
                for (ObjectNode c : aComments) aCommentsArr.add(c);

                ans.set("comments", aCommentsArr);
                answersArr.add(ans);
            }
            q.set("answers", answersArr);

            threadsOut.add(q);
        }

        File out = new File(OUTPUT_FILE);
        System.out.println("\nWriting threads to: " + out.getAbsolutePath());
        MAPPER.writeValue(out, threadsOut);
        System.out.println("Done. Total threads written = " + threadsOut.size());
    }

    private static List<ObjectNode> fetchQuestionsWithBody(int target) throws Exception {
        List<ObjectNode> all = new ArrayList<>();

        int page = 1;
        boolean hasMore = true;

        while (hasMore && all.size() < target) {
            String url = buildQuestionsListUrl(page, PAGE_SIZE);
            JsonNode root = getJsonWithRetries(url);

            List<ObjectNode> items = extractItemsAsObjectNodes(root);
            all.addAll(items);

            System.out.println("Questions page " + page + " collected, total=" + all.size());

            printQuota(root);
            sleepBackoffOrDefault(root);

            hasMore = root.path("has_more").asBoolean(false);
            page++;
        }

        if (all.size() > target) {
            all = all.subList(0, target);
        }
        return all;
    }

    private static Map<Long, List<ObjectNode>> fetchAnswersForQuestions(List<Long> qids) throws Exception {
        Map<Long, List<ObjectNode>> qidToAnswers = new HashMap<>();

        List<List<Long>> batches = batch(qids, QUESTION_ID_BATCH);
        int batchIndex = 1;

        for (List<Long> b : batches) {
            System.out.println("Fetching answers batch " + batchIndex + "/" + batches.size()
                    + " (question ids=" + b.size() + ")");
            batchIndex++;

            int page = 1;
            boolean hasMore = true;

            while (hasMore) {
                String url = buildQuestionsAnswersUrl(b, page, PAGE_SIZE);
                JsonNode root = getJsonWithRetries(url);

                for (ObjectNode ans : extractItemsAsObjectNodes(root)) {
                    long qid = ans.path("question_id").asLong(-1);
                    if (qid <= 0) continue;
                    qidToAnswers.computeIfAbsent(qid, k -> new ArrayList<>()).add(ans);
                }

                printQuota(root);
                sleepBackoffOrDefault(root);

                hasMore = root.path("has_more").asBoolean(false);
                page++;
            }

            politeSleep();
        }

        return qidToAnswers;
    }

    private static Map<Long, List<ObjectNode>> fetchCommentsForQuestions(List<Long> qids) throws Exception {
        Map<Long, List<ObjectNode>> qidToComments = new HashMap<>();

        List<List<Long>> batches = batch(qids, QUESTION_ID_BATCH);
        int batchIndex = 1;

        for (List<Long> b : batches) {
            System.out.println("Fetching question-comments batch " + batchIndex + "/" + batches.size()
                    + " (question ids=" + b.size() + ")");
            batchIndex++;

            int page = 1;
            boolean hasMore = true;

            while (hasMore) {
                String url = buildQuestionsCommentsUrl(b, page, PAGE_SIZE);
                JsonNode root = getJsonWithRetries(url);

                for (ObjectNode c : extractItemsAsObjectNodes(root)) {
                    long qid = c.path("post_id").asLong(-1);
                    if (qid <= 0) continue;
                    qidToComments.computeIfAbsent(qid, k -> new ArrayList<>()).add(c);
                }

                printQuota(root);
                sleepBackoffOrDefault(root);

                hasMore = root.path("has_more").asBoolean(false);
                page++;
            }

            politeSleep();
        }

        return qidToComments;
    }

    private static Map<Long, List<ObjectNode>> fetchCommentsForAnswers(List<Long> aids) throws Exception {
        Map<Long, List<ObjectNode>> aidToComments = new HashMap<>();
        if (aids.isEmpty()) return aidToComments;

        List<List<Long>> batches = batch(aids, ANSWER_ID_BATCH);
        int batchIndex = 1;

        for (List<Long> b : batches) {
            System.out.println("Fetching answer-comments batch " + batchIndex + "/" + batches.size()
                    + " (answer ids=" + b.size() + ")");
            batchIndex++;

            int page = 1;
            boolean hasMore = true;

            while (hasMore) {
                String url = buildAnswersCommentsUrl(b, page, PAGE_SIZE);
                JsonNode root = getJsonWithRetries(url);

                for (ObjectNode c : extractItemsAsObjectNodes(root)) {
                    long aid = c.path("post_id").asLong(-1);
                    if (aid <= 0) continue;
                    aidToComments.computeIfAbsent(aid, k -> new ArrayList<>()).add(c);
                }

                printQuota(root);
                sleepBackoffOrDefault(root);

                hasMore = root.path("has_more").asBoolean(false);
                page++;
            }

            politeSleep();
        }

        return aidToComments;
    }

    private static String buildQuestionsListUrl(int page, int pageSize) {
        // /questions?page=1&pagesize=1&order=desc&sort=activity&tagged=java%3Bmultithreading&site=stackoverflow&filter=withbody
        StringBuilder sb = new StringBuilder("https://api.stackexchange.com/" + API_VER + "/questions");
        sb.append("?page=").append(page);
        sb.append("&pagesize=").append(pageSize);
        sb.append("&order=").append(encode(QUESTIONS_ORDER));
        sb.append("&sort=").append(encode(QUESTIONS_SORT));
        sb.append("&tagged=").append(encode(TAGGED));
        sb.append("&site=").append(encode(SITE));
        sb.append("&filter=").append(encode(FILTER_WITH_BODY));
        appendKeyIfAny(sb);
        return sb.toString();
    }

    private static String buildQuestionsAnswersUrl(List<Long> qids, int page, int pageSize) {
        String ids = joinIds(qids);
        StringBuilder sb = new StringBuilder("https://api.stackexchange.com/" + API_VER + "/questions/");
        sb.append(ids).append("/answers");
        sb.append("?page=").append(page);
        sb.append("&pagesize=").append(pageSize);
        sb.append("&order=desc");
        sb.append("&sort=activity");
        sb.append("&site=").append(encode(SITE));
        sb.append("&filter=").append(encode(FILTER_WITH_BODY)); // ensure answer body exists
        appendKeyIfAny(sb);
        return sb.toString();
    }

    private static String buildQuestionsCommentsUrl(List<Long> qids, int page, int pageSize) {
        String ids = joinIds(qids);
        StringBuilder sb = new StringBuilder("https://api.stackexchange.com/" + API_VER + "/questions/");
        sb.append(ids).append("/comments");
        sb.append("?page=").append(page);
        sb.append("&pagesize=").append(pageSize);
        sb.append("&order=desc");
        sb.append("&sort=creation");
        sb.append("&site=").append(encode(SITE));
        sb.append("&filter=").append(encode(FILTER_WITH_BODY));
        appendKeyIfAny(sb);
        return sb.toString();
    }

    private static String buildAnswersCommentsUrl(List<Long> aids, int page, int pageSize) {
        String ids = joinIds(aids);
        StringBuilder sb = new StringBuilder("https://api.stackexchange.com/" + API_VER + "/answers/");
        sb.append(ids).append("/comments");
        sb.append("?page=").append(page);
        sb.append("&pagesize=").append(pageSize);
        sb.append("&order=desc");
        sb.append("&sort=creation");
        sb.append("&site=").append(encode(SITE));
        sb.append("&filter=").append(encode(FILTER_WITH_BODY));
        appendKeyIfAny(sb);
        return sb.toString();
    }

    private static void appendKeyIfAny(StringBuilder sb) {
        if (API_KEY != null && !API_KEY.isBlank()) {
            sb.append("&key=").append(encode(API_KEY));
        }
    }

    private static JsonNode getJsonWithRetries(String url) throws Exception {
        Exception last = null;

        for (int attempt = 1; attempt <= MAX_RETRIES; attempt++) {
            try {
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(url))
                        .timeout(Duration.ofSeconds(40))
                        .GET()
                        .build();

                HttpResponse<String> resp = CLIENT.send(request, HttpResponse.BodyHandlers.ofString());

                if (resp.statusCode() == 200) {
                    JsonNode root = MAPPER.readTree(resp.body());

                    if (root.has("error_id") || root.has("error_name")) {
                        System.err.println("API error response: " + root.toPrettyString());
                    }

                    return root;
                }

                System.err.println("HTTP " + resp.statusCode() + " on attempt " + attempt);
                System.err.println(shorten(resp.body(), 400));
                last = new RuntimeException("HTTP " + resp.statusCode());

            } catch (Exception e) {
                last = e;
                System.err.println("Request failed attempt " + attempt + ": " + e.getMessage());
            }

            long sleep = (long) (500L * attempt + ThreadLocalRandom.current().nextLong(300));
            Thread.sleep(sleep);
        }

        throw last != null ? last : new RuntimeException("Unknown request failure");
    }

    private static List<ObjectNode> extractItemsAsObjectNodes(JsonNode root) {
        List<ObjectNode> out = new ArrayList<>();
        JsonNode items = root.path("items");
        if (!items.isArray()) return out;

        for (JsonNode it : items) {
            if (it.isObject()) out.add((ObjectNode) it);
            else {
                ObjectNode wrapper = MAPPER.createObjectNode();
                wrapper.set("value", it);
                out.add(wrapper);
            }
        }
        return out;
    }

    private static void sleepBackoffOrDefault(JsonNode root) throws InterruptedException {
        JsonNode backoff = root.get("backoff");
        if (backoff != null && backoff.isInt()) {
            int sec = backoff.asInt();
            System.out.println("Backoff requested: " + sec + " seconds");
            Thread.sleep(sec * 1000L);
        } else {
            Thread.sleep(DEFAULT_SLEEP_MS);
        }
    }

    private static void politeSleep() throws InterruptedException {
        long extra = ThreadLocalRandom.current().nextLong(300, 900);
        Thread.sleep(extra);
    }

    private static void printQuota(JsonNode root) {
        int remaining = root.path("quota_remaining").asInt(-1);
        if (remaining >= 0) {
            System.out.println("quota_remaining = " + remaining);
        }
    }

    private static void ensureParentDirExists(String path) {
        File f = new File(path);
        File p = f.getParentFile();
        if (p != null && !p.exists()) p.mkdirs();
    }

    private static String joinIds(List<Long> ids) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ids.size(); i++) {
            if (i > 0) sb.append(';');
            sb.append(ids.get(i));
        }
        return sb.toString();
    }

    private static List<List<Long>> batch(List<Long> ids, int batchSize) {
        List<List<Long>> out = new ArrayList<>();
        for (int i = 0; i < ids.size(); i += batchSize) {
            out.add(ids.subList(i, Math.min(i + batchSize, ids.size())));
        }
        return out;
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String shorten(String s, int max) {
        if (s == null) return "";
        if (s.length() <= max) return s;
        return s.substring(0, max) + "...(truncated)";
    }
}
