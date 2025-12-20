package cs209a.finalproject_demo.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

@RestController
@RequestMapping("/api")
@CrossOrigin // 如果你前端不是同域（比如 3000/5173），先加上避免 CORS 报错
public class ApiController {

    @Autowired
    private JdbcTemplate jdbc;

    // 任务1：Topic Trends
    // 前端示例：GET /api/topic-trends?topic=java_multithreading&bucket=month
    @GetMapping("/topic-trends")
    public Map<String, Object> topicTrends(
            @RequestParam String topic,
            @RequestParam(defaultValue = "month") String bucket,
            @RequestParam(required = false) String from, // 可选：2023-01-01
            @RequestParam(required = false) String to    // 可选：2025-12-31
    ) {
        // TODO: 在这里接入数据库查询 + 聚合
        return Map.of(
                "ok", true,
                "topic", topic,
                "bucket", bucket,
                "from", from,
                "to", to,
                "data", List.of(
                        Map.of("bucket", "2025-01", "count", 12),
                        Map.of("bucket", "2025-02", "count", 18)
                )
        );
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
    // 前端示例：GET /api/solvability?days=7&highScore=5
    @GetMapping("/solvability")
    public Map<String, Object> solvability(
            @RequestParam(defaultValue = "7") int days,
            @RequestParam(defaultValue = "5") int highScore
    ) {
        // TODO: 在这里做 solvable/hard 分组 + 特征对比（至少3个特征）
        return Map.of(
                "ok", true,
                "days", days,
                "highScore", highScore,
                "solvableCount", 300,
                "hardCount", 700,
                "features", List.of(
                        Map.of("name", "avg_owner_reputation", "solvable", 1234.0, "hard", 321.0),
                        Map.of("name", "avg_body_length", "solvable", 1800.0, "hard", 600.0),
                        Map.of("name", "code_snippet_ratio", "solvable", 0.72, "hard", 0.31)
                )
        );
    }

    public static class PairFrequency {
        private String tagA;
        private String tagB;
        private int freq;
        public PairFrequency(String tagA, String tagB, int freq) {
            this.tagA = tagA;
            this.tagB = tagB;
            this.freq = freq;
        }
        public String getTagA() { return tagA; }
        public void setTagA(String tagA) { this.tagA = tagA; }
        public String getTagB() { return tagB; }
        public void setTagB(String tagB) { this.tagB = tagB; }
        public int getFreq() { return freq; }
        public void setFreq(int freq) { this.freq = freq; }
    }
}
