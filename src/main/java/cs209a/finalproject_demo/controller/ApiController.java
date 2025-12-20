package cs209a.finalproject_demo.controller;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.sql.Timestamp;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.LocalDate;
import java.time.LocalDateTime;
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

    // 任务2：Co-occurrence of Topics
    @GetMapping("/cooccurrence")
    public List<PairFrequency> cooccurrence(
            @RequestParam(defaultValue = "10") int topN,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to
    ) {
        String sql = """
                WITH t AS (
                    SELECT question_id, lower(tag) AS tag
                    FROM questions, unnest(tags) AS tag
                    WHERE (creation_date >= ?)
                      AND (creation_date <= ?)
                      AND lower(tag) <> 'java'
                )
                SELECT t1.tag AS tag_a,
                       t2.tag AS tag_b,
                       COUNT(DISTINCT t1.question_id) AS freq
                FROM t t1
                         JOIN t t2
                              ON t1.question_id = t2.question_id
                                  AND t1.tag < t2.tag
                GROUP BY tag_a, tag_b
                ORDER BY freq DESC
                LIMIT ?;
                
                """;

        Timestamp fromDate = (from == null)
                ? Timestamp.valueOf(LocalDate.parse("2000-01-01").atStartOfDay())
                : Timestamp.valueOf(LocalDate.parse(from).atStartOfDay());
        Timestamp toDate = (to == null)
                ? Timestamp.valueOf(LocalDateTime.now())
                : Timestamp.valueOf(LocalDate.parse(to).plusDays(1).atStartOfDay());

        List<PairFrequency> pairFrequencies = jdbc.query(
                sql,
                (rs, rowNum) -> new PairFrequency(
                        rs.getString("tag_a"),
                        rs.getString("tag_b"),
                        rs.getInt("freq")
                ),
                fromDate,
                toDate,
                topN
        );

        return pairFrequencies;
    }
    // 任务3：Common Pitfalls in Multithreading
    // 前端示例：GET /api/pitfalls?topN=15
    @GetMapping("/pitfalls")
    public Map<String, Object> pitfalls(@RequestParam(defaultValue = "15") int topN) {
        // TODO: 在这里做 regex/NLP 统计
        return Map.of(
                "ok", true,
                "topN", topN,
                "data", List.of(
                        Map.of("label", "deadlock", "count", 42, "example", "deadlock detected ..."),
                        Map.of("label", "race condition", "count", 35, "example", "non-atomic update ...")
                )
        );
    }

    // 任务4：Solvable vs Hard-to-Solve
    // 前端示例：GET /api/solvability
    @GetMapping("/solvability")
    public Map<String, List<SolvabilityScore>> solvability(@RequestParam(defaultValue = "5") int topN) {
        String sql = """
            WITH feat AS (
                SELECT 
                    q.question_id,
                    (q.accepted_answer_id IS NOT NULL) AS has_accepted,
                    EXISTS(
                        SELECT 1 FROM answers a
                        WHERE a.question_id = q.question_id
                          AND a.score >= 5
                    ) AS has_high_score,
                    EXTRACT(EPOCH FROM (
                        MIN(a.creation_date) - q.creation_date
                    )) / 3600.0 AS hours_to_first_answer,
                    (
                        q.body_content ILIKE '%<pre>%'
                        OR q.body_content ILIKE '%<code>%'
                        OR q.body_content LIKE '%```%'
                    ) AS has_code
                FROM questions q
                LEFT JOIN answers a ON a.question_id = q.question_id
                GROUP BY q.question_id, q.accepted_answer_id, q.body_content
            )
            SELECT * FROM feat;
            """;

        List<SolvabilityScore> solvabilityScores = jdbc.query(
                sql,
                (rs, n) -> new SolvabilityScore(
                        rs.getLong("question_id"),
                        rs.getBoolean("has_accepted"),
                        rs.getBoolean("has_high_score"),
                        rs.getDouble("hours_to_first_answer"),
                        rs.getBoolean("has_code")
                )
        );
        solvabilityScores.sort(Comparator.comparingDouble(SolvabilityScore::getScore));
        int n = Math.min(topN, solvabilityScores.size());
        List<SolvabilityScore> hardest = solvabilityScores.subList(0, n);
        List<SolvabilityScore> easiest = solvabilityScores.subList(solvabilityScores.size() - n, solvabilityScores.size());
        Map<String, List<SolvabilityScore>> results = new HashMap<>();
        results.put("hardest", hardest);
        results.put("easiest", easiest);
        return results;
    }

    public static class PairFrequency {
        private final String tagA;
        private final String tagB;
        private final int freq;
        public PairFrequency(String tagA, String tagB, int freq) {
            this.tagA = tagA;
            this.tagB = tagB;
            this.freq = freq;
        }
        public String getTagA() { return tagA; }
        public String getTagB() { return tagB; }
        public int getFreq() { return freq; }
    }
    public static class SolvabilityScore {
        private final long questionId;
        private final boolean hasAccepted;
        private final boolean hasHighScore;
        private final Double hoursToFirstAnswer;
        private final boolean hasCode;
        private final double score;
        public SolvabilityScore(long id, boolean accepted, boolean highScore,
                                Double time, boolean code) {
            this.questionId = id;
            this.hasAccepted = accepted;
            this.hasHighScore = highScore;
            this.hoursToFirstAnswer = time == null ? 999.0 : time;
            this.hasCode = code;
            // normalize time (max 72 hours)
            double tNorm = Math.min(1.0, hoursToFirstAnswer / 72.0);
            double s = 0.6 * (hasAccepted ? 1 : 0)
                    + 0.3 * (hasHighScore ? 1 : 0)
                    + 0.1 * (hasCode ? 1 : 0)
                    - 0.01 * tNorm;
            this.score = Math.max(0, Math.min(1, s));
        }
        public long getQuestionId() { return questionId; }
        public double getScore() { return score; }
    }

}
