package cs209a.finalproject_demo;

import java.io.InputStream;
import java.sql.*;
import java.util.*;
import java.util.regex.Pattern;

public class PitfallPrecompute {
    private static final List<PitfallRule> RULES = List.of(

            PitfallRule.any("Deadlock",
                    kw("deadlock", "deadlocked", "jstack", "thread dump"),
                    re("\\bdeadlock\\b", "java-level deadlock", "waiting to lock", "locked\\s+<")
            ),

            PitfallRule.any("Race Condition",
                    kw("race condition", "data race", "non-atomic", "not thread safe"),
                    re("\\brace condition\\b", "\\bdata race\\b", "non-atomic", "not\\s+thread\\s+safe")
            ),

            PitfallRule.any("Visibility / volatile",
                    kw("volatile", "visibility", "happens-before", "java memory model"),
                    re("\\bvolatile\\b", "happens-?before", "java memory model", "stale\\s+value")
            ),

            PitfallRule.any("wait/notify misuse",
                    kw("wait(", "notify(", "notifyall(", "illegalmonitorstateexception"),
                    re("\\bwait\\s*\\(", "\\bnotify\\s*\\(", "\\bnotifyall\\s*\\(", "illegalmonitorstateexception")
            ),

            PitfallRule.any("Thread pool misuse",
                    kw("executorservice", "threadpoolexecutor", "executors", "shutdown(", "rejectedexecutionexception"),
                    re("\\bexecutorservice\\b", "\\bthreadpoolexecutor\\b", "rejectedexecutionexception", "awaittermination")
            ),

            PitfallRule.any("Future/CompletableFuture misuse",
                    kw("future", "completablefuture", "completionstage", "timeoutexception", "completionexception"),
                    re("\\bfuture\\b", "\\bcompletablefuture\\b", "timeoutexception", "completionexception")
            ),

            PitfallRule.any("Synchronization misuse",
                    kw("synchronized", "reentrantlock", "readwritelock", "lock(", "unlock("),
                    re("\\bsynchronized\\b", "\\breentrantlock\\b", "readwritelock", "illegalmonitorstateexception")
            ),

            PitfallRule.any("Concurrent collections misuse",
                    kw("concurrenthashmap", "copyonwritearraylist", "blockingqueue", "concurrentmodificationexception"),
                    re("\\bconcurrenthashmap\\b", "\\bcopyonwritearraylist\\b", "concurrentmodificationexception")
            ),

            PitfallRule.any("Atomic/CAS pitfalls",
                    kw("atomicinteger", "atomiclong", "compareandset", "cas", "aba problem"),
                    re("\\batomic(integer|long|reference)\\b", "compareandset", "\\bcas\\b", "aba problem")
            ),

            PitfallRule.any("Thread-safety of common classes",
                    kw("simpledateformat", "stringbuilder", "stringbuffer", "datetimeformatter", "threadlocal"),
                    re("\\bsimpledateformat\\b", "\\bstringbuilder\\b", "\\bthreadlocal\\b", "shared\\s+instance")
            )
    );

    public static void main(String[] args) throws Exception {
        Properties props = new Properties();
        try (InputStream in = PitfallPrecompute.class
                .getClassLoader()
                .getResourceAsStream("application.properties")) {
            props.load(in);
        }

        String url = props.getProperty("spring.datasource.url");
        String user = props.getProperty("spring.datasource.username");
        String pass = props.getProperty("spring.datasource.password");




        try (Connection conn = DriverManager.getConnection(url, user, pass)) {
            conn.setAutoCommit(false);

            ensurePitfallsColumn(conn);

            String scanSql = """
                SELECT
                    q.question_id,
                    COALESCE(q.title, '') AS title,
                    COALESCE(q.body_content, '') AS q_body,
                    COALESCE(a.body_content, '') AS acc_body
                FROM questions q
                LEFT JOIN answers a
                       ON a.question_id = q.question_id
                      AND a.is_accepted = true
                WHERE q.tags::text ILIKE '%multithreading%'
                   OR q.tags::text ILIKE '%concurrency%'
                """;

            String updateSql =
                    "UPDATE questions SET pitfalls = ?::text[] WHERE question_id = ?";

            int processed = 0;
            int updated = 0;

            try (PreparedStatement psScan = conn.prepareStatement(scanSql);
                 PreparedStatement psUpdate = conn.prepareStatement(updateSql);
                 ResultSet rs = psScan.executeQuery()) {

                while (rs.next()) {
                    long qid = rs.getLong("question_id");

                    String text = normalize(
                            rs.getString("title") + "\n" +
                                    rs.getString("q_body") + "\n" +
                                    rs.getString("acc_body")
                    );

                    List<String> labels = matchPitfalls(text);
                    String pgArray = toPgTextArray(labels);

                    psUpdate.setString(1, pgArray);
                    psUpdate.setLong(2, qid);
                    psUpdate.executeUpdate();

                    processed++;
                    updated++;

                    if (processed % 500 == 0) {
                        conn.commit();
                        System.out.printf("Processed %d questions%n", processed);
                    }
                }
            }

            conn.commit();
            System.out.printf("Done. Total processed=%d%n", processed);
        }
    }

    private static void ensurePitfallsColumn(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute("ALTER TABLE questions ADD COLUMN IF NOT EXISTS pitfalls text[]");
            st.execute("CREATE INDEX IF NOT EXISTS idx_questions_pitfalls_gin ON questions USING GIN (pitfalls)");
        }
    }

    private static List<String> matchPitfalls(String text) {
        List<String> out = new ArrayList<>();
        for (PitfallRule r : RULES) {
            if (r.matches(text)) out.add(r.label);
        }
        return out.stream().distinct().toList();
    }

    private static String normalize(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    private static String toPgTextArray(List<String> labels) {
        if (labels.isEmpty()) return "{}";
        StringBuilder sb = new StringBuilder("{");
        for (int i = 0; i < labels.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append("\"").append(labels.get(i).replace("\"", "\\\"")).append("\"");
        }
        sb.append("}");
        return sb.toString();
    }

    private static List<String> kw(String... xs) {
        return Arrays.stream(xs).map(String::toLowerCase).toList();
    }

    private static List<Pattern> re(String... rs) {
        List<Pattern> out = new ArrayList<>();
        for (String r : rs) out.add(Pattern.compile(r, Pattern.CASE_INSENSITIVE));
        return out;
    }

    private static class PitfallRule {
        final String label;
        final List<String> keywordsAny;
        final List<Pattern> regexAny;

        private PitfallRule(String label, List<String> k, List<Pattern> r) {
            this.label = label;
            this.keywordsAny = k;
            this.regexAny = r;
        }

        static PitfallRule any(String label, List<String> k, List<Pattern> r) {
            return new PitfallRule(label, k, r);
        }

        boolean matches(String text) {
            for (String k : keywordsAny) {
                if (text.contains(k)) return true;
            }
            for (Pattern p : regexAny) {
                if (p.matcher(text).find()) return true;
            }
            return false;
        }
    }
}
