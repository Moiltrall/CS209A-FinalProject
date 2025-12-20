package cs209a.finalproject_demo.controller;

import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api")
@CrossOrigin // 如果你前端不是同域（比如 3000/5173），先加上避免 CORS 报错
public class ApiController {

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
    // 前端示例：GET /api/cooccurrence?topN=10
    @GetMapping("/cooccurrence")
    public Map<String, Object> cooccurrence(@RequestParam(defaultValue = "10") int topN) {
        // TODO: 在这里做 tags pair 统计
        return Map.of(
                "ok", true,
                "topN", topN,
                "data", List.of(
                        Map.of("topicA", "spring-boot", "topicB", "security", "count", 56),
                        Map.of("topicA", "concurrency", "topicB", "testing", "count", 41)
                )
        );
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
}
