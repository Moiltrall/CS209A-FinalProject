package cs209a.finalproject_demo.scripts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.File;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 离线数据收集脚本：
 * 使用 StackExchange /questions 接口
 *   - tagged=java;multithreading
 *   - filter=withbody
 *   - sort=activity, order=desc
 *
 * 抓取至少 TARGET_THREADS 个问题，保存为一个 JSON 数组文件。
 */
public class DataCollector {

    /** 至少抓多少个线程（题目要求 >= 1000，这里就用 1000） */
    private static final int TARGET_THREADS = 1000;

    /** StackExchange API 基本信息 */
    private static final String BASE_URL = "https://api.stackexchange.com/2.3/questions";
    private static final String SITE = "stackoverflow";
    // 多个标签用分号分隔：java;multithreading
    private static final String TAGGED = "java;multithreading";
    private static final String FILTER = "withbody"; // 关键：带 body

    /** 单页大小：示例是 1，这里用 100 更高效 */
    private static final int PAGE_SIZE = 100;

    /** 输出文件路径（相对项目根目录） */
    private static final String OUTPUT_FILE = "src/main/resources/data/java_multithreading_questions_withbody.json";

    public static void main(String[] args) throws Exception {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();

        ObjectMapper mapper = new ObjectMapper();
        mapper.enable(SerializationFeature.INDENT_OUTPUT);

        List<JsonNode> allItems = new ArrayList<>();

        int page = 1;
        boolean hasMore = true;

        // 确保输出目录存在
        File outFile = new File(OUTPUT_FILE);
        File parent = outFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }

        while (hasMore && allItems.size() < TARGET_THREADS) {
            String url = buildUrl(page);
            System.out.println("Requesting page " + page + " -> " + url);

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(30))
                    .GET()
                    .build();

            HttpResponse<String> response =
                    client.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() != 200) {
                System.err.println("HTTP error: " + response.statusCode());
                System.err.println(response.body());
                break;
            }

            JsonNode root = mapper.readTree(response.body());

            JsonNode items = root.path("items");
            if (items.isArray()) {
                for (JsonNode item : items) {
                    allItems.add(item);
                }
            }

            System.out.println("Collected so far: " + allItems.size());

            hasMore = root.path("has_more").asBoolean(false);
            int quotaRemaining = root.path("quota_remaining").asInt(-1);
            if (quotaRemaining >= 0) {
                System.out.println("quota_remaining = " + quotaRemaining);
                if (quotaRemaining == 0) {
                    System.err.println("Quota exhausted, stopping.");
                    break;
                }
            }

            // 处理 backoff（如果 API 要求你等待）
            JsonNode backoffNode = root.get("backoff");
            if (backoffNode != null && backoffNode.isInt()) {
                int backoffSeconds = backoffNode.asInt();
                System.out.println("Backoff requested: " + backoffSeconds + " seconds");
                Thread.sleep(backoffSeconds * 1000L);
            } else {
                // 正常也稍微 sleep 一下，礼貌一点
                Thread.sleep(1000L);
            }

            page++;
        }

        // 如果多了，只要前 TARGET_THREADS 个
        if (allItems.size() > TARGET_THREADS) {
            allItems = allItems.subList(0, TARGET_THREADS);
        }

        System.out.println("Writing " + allItems.size() + " questions to " + OUTPUT_FILE);
        mapper.writeValue(outFile, allItems);
        System.out.println("Done.");
    }

    /**
     * 构造请求 URL:
     *   https://api.stackexchange.com/2.3/questions
     *     ?page=...
     *     &pagesize=...
     *     &order=desc
     *     &sort=activity
     *     &tagged=java%3Bmultithreading
     *     &site=stackoverflow
     *     &filter=withbody
     */
    private static String buildUrl(int page) {
        StringBuilder sb = new StringBuilder(BASE_URL);
        sb.append("?page=").append(page);
        sb.append("&pagesize=").append(PAGE_SIZE);
        sb.append("&order=desc");
        sb.append("&sort=activity"); // 按你的示例：activity
        sb.append("&tagged=").append(encode(TAGGED));
        sb.append("&site=").append(encode(SITE));
        sb.append("&filter=").append(encode(FILTER));
        // 如果你申请了 key，可以在这里追加：&key=YOUR_KEY
        return sb.toString();
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
