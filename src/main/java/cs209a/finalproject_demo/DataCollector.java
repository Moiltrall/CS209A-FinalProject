package cs209a.finalproject_demo.scripts;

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

/**
 * Offline StackExchange data collector:
 * 1) GET /questions?tagged=...&filter=withbody
 * 2) GET /questions/{ids}/answers?filter=withbody
 * 3) GET /questions/{ids}/comments?filter=withbody
 * 4) GET /answers/{ids}/comments?filter=withbody
 *
 * Assemble into "thread" objects:
 * {
 *   ... question fields ...,
 *   "comments": [...],
 *   "answers": [
 *      { ... answer fields ..., "comments": [...] }
 *   ]
 * }
 *
 * Notes:
 * - Uses batching for {ids} to reduce quota usage
 * - Handles "backoff" field from API response
 * - Retries transient errors
 */
public class DataCollector {

    // ======== Config ========
    private static final int TARGET_THREADS = 1000;

    // Page size for listing /questions and for paged answers/comments
    private static final int PAGE_SIZE = 100;

    // Batch sizes for /{ids}/... endpoints (tune as you like)
    private static final int QUESTION_ID_BATCH = 80; // /questions/{ids}/answers, /questions/{ids}/comments
    private static final int ANSWER_ID_BATCH = 100;  // /answers/{ids}/comments

    private static final String API_VER = "2.3";
    private static final String SITE = "stackoverflow";
    private static final String FILTER_WITH_BODY = "withbody";

    // You can add &key=... to increase quota; keep empty if not using
    private static final String API_KEY = ""; // e.g. "YOUR_KEY"

    // Questions query (your example)
    private static final String TAGGED = "java;collections";
    private static final String QUESTIONS_SORT = "activity";
    private static final String QUESTIONS_ORDER = "desc";

    private static final String OUTPUT_FILE =
            "src/main/resources/data/java_collections_threads_with_answers_comments.json";

    // Rate limiting friendliness
    private static final long DEFAULT_SLEEP_MS = 300; // avoid bursts
    private static final int MAX_RETRIES = 4;

    // ======== HTTP + JSON ========
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT);

    // ======== Entrypoint ========
    public static void main(String[] args) throws Exception {

        ensureParentDirExists(OUTPUT_FILE);

        // 1) Collect questions (with body)
        List<ObjectNode> questions = fetchQuestionsWithBody(TARGET_THREADS);

        // Build index: question_id -> question node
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

        // 2) Collect answers for all questions (with body), grouped by question_id
        Map<Long, List<ObjectNode>> qidToAnswers = fetchAnswersForQuestions(questionIds);

        // Gather all answer_ids for Phase 4
        List<Long> allAnswerIds = new ArrayList<>();
        for (Map.Entry<Long, List<ObjectNode>> e : qidToAnswers.entrySet()) {
            for (ObjectNode ans : e.getValue()) {
                long aid = ans.path("answer_id").asLong(-1);
                if (aid > 0) allAnswerIds.add(aid);
            }
        }

        System.out.println("\n== Phase 2 done: total answers = " + allAnswerIds.size() + " ==");

        // 3) Collect comments on questions, grouped by question_id
        Map<Long, List<ObjectNode>> qidToComments = fetchCommentsForQuestions(questionIds);
        System.out.println("\n== Phase 3 done: question comments groups = " + qidToComments.size() + " ==");

        // 4) Collect comments on answers, grouped by answer_id
        Map<Long, List<ObjectNode>> aidToComments = fetchCommentsForAnswers(allAnswerIds);
        System.out.println("\n== Phase 4 done: answer comments groups = " + aidToComments.size() + " ==");

        // 5) Assemble threads
        ArrayNode threadsOut = MAPPER.createArrayNode();

        for (long qid : questionIds) {
            ObjectNode q = qidToQuestion.get(qid);
            if (q == null) continue;

            // Attach question comments
            ArrayNode qCommentsArr = MAPPER.createArrayNode();
            List<ObjectNode> qComments = qidToComments.getOrDefault(qid, List.of());
            for (ObjectNode c : qComments) qCommentsArr.add(c);
            q.set("comments", qCommentsArr);

            // Attach answers + answer comments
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

        // 6) Write to file
        File out = new File(OUTPUT_FILE);
        System.out.println("\nWriting threads to: " + out.getAbsolutePath());
        MAPPER.writeValue(out, threadsOut);
        System.out.println("Done. Total threads written = " + threadsOut.size());
    }

    // ======== Phase 1: /questions list ========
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

    // ======== Phase 2: /questions/{ids}/answers ========
    private static Map<Long, List<ObjectNode>> fetchAnswersForQuestions(List<Long> qids) throws Exception {
        Map<Long, List<ObjectNode>> qidToAnswers = new HashMap<>();

        List<List<Long>> batches = batch(qids, QUESTION_ID_BATCH);
        int batchIndex = 1;

        for (List<Long> b : batches) {
            System.out.println("Fetching answers batch " + batchIndex + "/" + batches.size()
                    + " (question ids=" + b.size() + ")");
            batchIndex++;

            // This endpoint can be paged (has_more). We must loop pages.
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

    // ======== Phase 3: /questions/{ids}/comments ========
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
                    // For comments, "post_id" is the question_id (for /questions/{ids}/comments)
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

    // ======== Phase 4: /answers/{ids}/comments ========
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
                    // For comments, "post_id" is the answer_id (for /answers/{ids}/comments)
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

    // ======== URL builders ========
    private static String buildQuestionsListUrl(int page, int pageSize) {
        // matches your example style:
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
        // comments bodies are usually included, but using withbody is fine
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

    // ======== HTTP helpers ========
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

                    // If API returns error_name/message, surface it
                    if (root.has("error_id") || root.has("error_name")) {
                        System.err.println("API error response: " + root.toPrettyString());
                    }

                    return root;
                }

                // 502/503/504 etc. retry
                System.err.println("HTTP " + resp.statusCode() + " on attempt " + attempt);
                System.err.println(shorten(resp.body(), 400));
                last = new RuntimeException("HTTP " + resp.statusCode());

            } catch (Exception e) {
                last = e;
                System.err.println("Request failed attempt " + attempt + ": " + e.getMessage());
            }

            // exponential-ish backoff + jitter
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
                // Shouldn't happen, but keep safe
                ObjectNode wrapper = MAPPER.createObjectNode();
                wrapper.set("value", it);
                out.add(wrapper);
            }
        }
        return out;
    }

    // ======== Throttle helpers ========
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
        // small random sleep between batches to be nice
        long extra = ThreadLocalRandom.current().nextLong(300, 900);
        Thread.sleep(extra);
    }

    private static void printQuota(JsonNode root) {
        int remaining = root.path("quota_remaining").asInt(-1);
        if (remaining >= 0) {
            System.out.println("quota_remaining = " + remaining);
        }
    }

    // ======== Utility ========
    private static void ensureParentDirExists(String path) {
        File f = new File(path);
        File p = f.getParentFile();
        if (p != null && !p.exists()) p.mkdirs();
    }

    private static String joinIds(List<Long> ids) {
        // StackExchange expects semicolon separated IDs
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
