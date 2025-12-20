package cs209a.finalproject_demo.controller;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.sql.Timestamp;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

@RestController
@RequestMapping("/api")
@CrossOrigin
public class ApiController {

    private final JdbcTemplate jdbc;

    public ApiController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Topic trends endpoint:
     * Example:
     *   GET /api/topic-trends?topic=multithreading&from=2023-01-01&to=2025-12-31&bins=5
     *
     * Returns 5 bins, each bin has:
     *   questions: #questions created in bin
     *   answers:   #answers created in bin, whose question matches topic
     *   comments:  #comments created in bin, on question or on answers of topic questions
     */
    @GetMapping("/topic-trends")
    public Map<String, Object> topicTrends(
            @RequestParam String topic,
            @RequestParam String from,
            @RequestParam String to,
            @RequestParam(defaultValue = "5") int bins
    ) {
        if (bins <= 0) bins = 5;
        if (bins > 50) bins = 50; // 防止前端乱传导致太多SQL

        // 1) topic -> tag keywords (你可以按需要扩充)
        List<String> tagKeywords = topicToTags(topic);
        if (tagKeywords.isEmpty()) {
            return Map.of(
                    "ok", false,
                    "message", "Unknown topic: " + topic
            );
        }

        // 2) parse dates
        LocalDate fromDate = LocalDate.parse(from, DateTimeFormatter.ISO_LOCAL_DATE);
        LocalDate toDate = LocalDate.parse(to, DateTimeFormatter.ISO_LOCAL_DATE);

        // 右开区间：[from, toExclusive)
        Instant start = fromDate.atStartOfDay(ZoneId.systemDefault()).toInstant();
        Instant endExclusive = toDate.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant();

        long totalSeconds = Duration.between(start, endExclusive).getSeconds();
        if (totalSeconds <= 0) {
            return Map.of("ok", false, "message", "Invalid time range: from must be <= to");
        }

        long binSeconds = Math.max(1, totalSeconds / bins);

        // 3) build WHERE clause for topic (based on tags)
        // 简单做法：tags::text ILIKE '%xxx%'，够用且好解释
        // 更严谨可以用 tags && ARRAY[...] 之类的操作符（后面再优化）
        String topicWhere = buildTagsWhereClause(tagKeywords);

        // 4) per-bin query
        List<Map<String, Object>> series = new ArrayList<>();

        for (int i = 0; i < bins; i++) {
            Instant binStart = start.plusSeconds((long) i * binSeconds);
            Instant binEnd = (i == bins - 1) ? endExclusive : start.plusSeconds((long) (i + 1) * binSeconds);

            Timestamp tsStart = Timestamp.from(binStart);
            Timestamp tsEnd = Timestamp.from(binEnd);

            long qCount = countQuestions(topicWhere, tagKeywords, tsStart, tsEnd);
            long aCount = countAnswers(topicWhere, tagKeywords, tsStart, tsEnd);
            long cCount = countComments(topicWhere, tagKeywords, tsStart, tsEnd);

            Map<String, Object> point = new LinkedHashMap<>();
            point.put("index", i);
            point.put("start", binStart.toString());
            point.put("end", binEnd.toString());
            point.put("questions", qCount);
            point.put("answers", aCount);
            point.put("comments", cCount);

            series.add(point);
        }

        return Map.of(
                "ok", true,
                "topic", topic,
                "tags", tagKeywords,
                "from", from,
                "to", to,
                "bins", bins,
                "data", series
        );
    }

    // ======== SQL: questions count ========
    private long countQuestions(String topicWhere, List<String> tags, Timestamp start, Timestamp end) {
        String sql = """
                SELECT COUNT(*)
                FROM questions q
                WHERE (%s)
                  AND q.creation_date >= ?
                  AND q.creation_date <  ?
                """.formatted(topicWhere);

        Object[] args = buildArgs(tags, start, end);
        return jdbc.queryForObject(sql, Long.class, args);
    }

    // ======== SQL: answers count (answers created in bin; topic determined by parent question tags) ========
    private long countAnswers(String topicWhere, List<String> tags, Timestamp start, Timestamp end) {
        String sql = """
                SELECT COUNT(*)
                FROM answers a
                JOIN questions q ON q.question_id = a.question_id
                WHERE (%s)
                  AND a.creation_date >= ?
                  AND a.creation_date <  ?
                """.formatted(topicWhere);

        Object[] args = buildArgs(tags, start, end);
        return jdbc.queryForObject(sql, Long.class, args);
    }

    // ======== SQL: comments count (question comments + answer comments) ========
    private long countComments(String topicWhere, List<String> tags, Timestamp start, Timestamp end) {
        // 1) comments on questions
        String sqlQuestionComments = """
                SELECT COUNT(*)
                FROM comments c
                JOIN questions q ON q.question_id = c.post_id
                WHERE c.post_type = 'question'
                  AND (%s)
                  AND c.creation_date >= ?
                  AND c.creation_date <  ?
                """.formatted(topicWhere);

        // 2) comments on answers (need join answers -> questions)
        String sqlAnswerComments = """
                SELECT COUNT(*)
                FROM comments c
                JOIN answers a ON a.answer_id = c.post_id
                JOIN questions q ON q.question_id = a.question_id
                WHERE c.post_type = 'answer'
                  AND (%s)
                  AND c.creation_date >= ?
                  AND c.creation_date <  ?
                """.formatted(topicWhere);

        Object[] args = buildArgs(tags, start, end);

        long qC = jdbc.queryForObject(sqlQuestionComments, Long.class, args);
        long aC = jdbc.queryForObject(sqlAnswerComments, Long.class, args);
        return qC + aC;
    }

    // ======== helper: topic -> tag keywords ========
    private List<String> topicToTags(String topic) {
        String t = topic.trim().toLowerCase(Locale.ROOT);

        // 你现在 resources/data 里有：
        // java_collections / java_generics / java_io / java_lambda / java_multithreading
        // 这里保持一致即可
        return switch (t) {
            case "generics", "java_generics" -> List.of("generics");
            case "collections", "java_collections" -> List.of("collections", "java-collections");
            case "io", "java_io" -> List.of("io", "java-io", "file-io");
            case "lambda", "java_lambda" -> List.of("lambda", "java-stream", "stream");
            case "multithreading", "java_multithreading" -> List.of("multithreading", "concurrency");
            // 你后面扩展：socket/reflection/spring-boot 等
            case "socket" -> List.of("sockets", "java-sockets", "socket");
            case "reflection" -> List.of("reflection");
            case "spring-boot", "springboot" -> List.of("spring-boot");
            default -> List.of();
        };
    }

    // ======== helper: build tags where clause ========
    // produces: (q.tags::text ILIKE ? OR q.tags::text ILIKE ? ...)
    // 注意这里的表别名用 q（questions join 时也是 q）
    private String buildTagsWhereClause(List<String> tagKeywords) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < tagKeywords.size(); i++) {
            if (i > 0) sb.append(" OR ");
            sb.append("q.tags::text ILIKE ?");
        }
        return sb.toString();
    }

    // args order must match:
    //   [tagLike1, tagLike2, ... , start, end]
    private Object[] buildArgs(List<String> tags, Timestamp start, Timestamp end) {
        Object[] args = new Object[tags.size() + 2];
        for (int i = 0; i < tags.size(); i++) {
            args[i] = "%" + tags.get(i) + "%";
        }
        args[tags.size()] = start;
        args[tags.size() + 1] = end;
        return args;
    }

    // for queries that all have (topicWhere) then (start,end)
    private Object[] buildArgs(List<String> tags, Timestamp start, Timestamp end, Object... extra) {
        List<Object> all = new ArrayList<>();
        for (String s : tags) all.add("%" + s + "%");
        all.add(start);
        all.add(end);
        all.addAll(Arrays.asList(extra));
        return all.toArray();
    }
}
