package cs209a.finalproject_demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;

import java.io.File;
import java.sql.*;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

public class ImportJsonToPostgres {

    private static final int BATCH_SIZE = 500;

    public static void main(String[] args) throws Exception {
        String jdbcUrl = "jdbc:postgresql://localhost:5432/postgres";
        String dbUser = "wugujiliu";
        String dbPass = System.getenv("DB_PASSWORD");
        String jsonFile = "./src/main/resources/data/java_collections_threads.json";

        try {
            Class.forName("org.postgresql.Driver");
        } catch (ClassNotFoundException e) {
            System.err.println("Postgres JDBC driver not found. Make sure dependency is on classpath.");
            throw e;
        }

        ObjectMapper mapper = new ObjectMapper();
        JsonNode root = mapper.readTree(new File(jsonFile));
        if (!root.isArray()) {
            System.err.println("Input JSON must be an array of questions.");
            System.exit(3);
        }

        try (Connection conn = DriverManager.getConnection(jdbcUrl, dbUser, dbPass)) {
            conn.setAutoCommit(false);

            String upsertQuestionSql =
                    "INSERT INTO questions (question_id, tags, is_answered, view_count, answer_count, score, last_activity_date, creation_date, last_edit_date, link, title, body_content, owner_reputation, accepted_answer_id) " +
                            "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?) " +
                            "ON CONFLICT (question_id) DO UPDATE SET tags = EXCLUDED.tags, is_answered = EXCLUDED.is_answered, view_count = EXCLUDED.view_count, answer_count = EXCLUDED.answer_count, score = EXCLUDED.score, last_activity_date = EXCLUDED.last_activity_date, creation_date = EXCLUDED.creation_date, last_edit_date = EXCLUDED.last_edit_date, link = EXCLUDED.link, title = EXCLUDED.title, body_content = EXCLUDED.body_content, owner_reputation = EXCLUDED.owner_reputation;";

            String upsertThreadSql =
                    "INSERT INTO threads (question_id, answer_ids, question_comment_ids, answer_comment_ids) " +
                            "VALUES (?,?,?,?) " +
                            "ON CONFLICT (question_id) DO UPDATE SET answer_ids = EXCLUDED.answer_ids, question_comment_ids = EXCLUDED.question_comment_ids, answer_comment_ids = EXCLUDED.answer_comment_ids;";

            String upsertAnswerSql =
                    "INSERT INTO answers (answer_id, question_id, is_accepted, community_owned_date, score, last_activity_date, last_edit_date, creation_date, body_content, owner_reputation) " +
                            "VALUES (?,?,?,?,?,?,?,?,?,?) " +
                            "ON CONFLICT (answer_id) DO UPDATE SET question_id = EXCLUDED.question_id, is_accepted = EXCLUDED.is_accepted, community_owned_date = EXCLUDED.community_owned_date, score = EXCLUDED.score, last_activity_date = EXCLUDED.last_activity_date, last_edit_date = EXCLUDED.last_edit_date, creation_date = EXCLUDED.creation_date, body_content = EXCLUDED.body_content, owner_reputation = EXCLUDED.owner_reputation;";

            String upsertCommentSql =
                    "INSERT INTO comments (comment_id, post_id, post_type, edited, score, creation_date, body_content, owner_reputation) " +
                            "VALUES (?,?,?,?,?,?,?,?) " +
                            "ON CONFLICT (comment_id) DO UPDATE SET post_id = EXCLUDED.post_id, post_type = EXCLUDED.post_type, edited = EXCLUDED.edited, score = EXCLUDED.score, creation_date = EXCLUDED.creation_date, body_content = EXCLUDED.body_content, owner_reputation = EXCLUDED.owner_reputation;";

            try (PreparedStatement psQ = conn.prepareStatement(upsertQuestionSql);
                 PreparedStatement psT = conn.prepareStatement(upsertThreadSql);
                 PreparedStatement psA = conn.prepareStatement(upsertAnswerSql);
                 PreparedStatement psC = conn.prepareStatement(upsertCommentSql)) {

                int count = 0;
                Iterator<JsonNode> it = root.elements();
                while (it.hasNext()) {
                    JsonNode questionNode = it.next();

                    Long questionId = getLong(questionNode, "question_id");
                    if (questionId == null) {
                        System.out.println("Skipping element with no question_id");
                        continue;
                    }

                    String[] tags = null;
                    if (questionNode.has("tags") && questionNode.get("tags").isArray()) {
                        List<String> tlist = mapper.convertValue(questionNode.get("tags"), new TypeReference<List<String>>() {});
                        tags = tlist.toArray(new String[0]);
                    }

                    Boolean isAnswered = getBoolean(questionNode, "is_answered");
                    Integer viewCount = getInt(questionNode, "view_count");
                    Integer answerCount = getInt(questionNode, "answer_count");
                    Integer score = getInt(questionNode, "score");
                    Timestamp lastActivity = epochToTs(getLong(questionNode, "last_activity_date"));
                    Timestamp creationDate = epochToTs(getLong(questionNode, "creation_date"));
                    Timestamp lastEdit = epochToTs(getLong(questionNode, "last_edit_date"));
                    String link = getString(questionNode, "link");
                    String title = getString(questionNode, "title");
                    String body = getString(questionNode, "body");

                    Integer questionOwnerRep = getOwnerReputation(questionNode);
                    Long acceptedAnswerId = getLong(questionNode, "accepted_answer_id");

                    psQ.setLong(1, questionId);
                    if (tags != null) {
                        Array sqlTags = conn.createArrayOf("text", tags);
                        psQ.setArray(2, sqlTags);
                    } else {
                        psQ.setNull(2, Types.ARRAY);
                    }
                    if (isAnswered != null) psQ.setBoolean(3, isAnswered); else psQ.setNull(3, Types.BOOLEAN);
                    if (viewCount != null) psQ.setInt(4, viewCount); else psQ.setNull(4, Types.INTEGER);
                    if (answerCount != null) psQ.setInt(5, answerCount); else psQ.setNull(5, Types.INTEGER);
                    if (score != null) psQ.setInt(6, score); else psQ.setNull(6, Types.INTEGER);
                    if (lastActivity != null) psQ.setTimestamp(7, lastActivity); else psQ.setNull(7, Types.TIMESTAMP);
                    if (creationDate != null) psQ.setTimestamp(8, creationDate); else psQ.setNull(8, Types.TIMESTAMP);
                    if (lastEdit != null) psQ.setTimestamp(9, lastEdit); else psQ.setNull(9, Types.TIMESTAMP);
                    if (link != null) psQ.setString(10, link); else psQ.setNull(10, Types.VARCHAR);
                    if (title != null) psQ.setString(11, title); else psQ.setNull(11, Types.VARCHAR);
                    if (body != null) psQ.setString(12, body); else psQ.setNull(12, Types.VARCHAR);
                    if (questionOwnerRep != null) psQ.setInt(13, questionOwnerRep); else psQ.setNull(13, Types.INTEGER);
                    if (acceptedAnswerId != null) psQ.setLong(14, acceptedAnswerId); else psQ.setNull(14, Types.BIGINT);

                    psQ.addBatch();

                    List<Long> answerIdsList = new ArrayList<>();
                    List<Long> qCommentIdsList = new ArrayList<>();
                    List<Long> aCommentIdsList = new ArrayList<>();

                    if (questionNode.has("comments") && questionNode.get("comments").isArray()) {
                        for (JsonNode qc : questionNode.get("comments")) {
                            Long cid = getLong(qc, "comment_id");
                            if (cid != null) qCommentIdsList.add(cid);
                        }
                    }

                    if (questionNode.has("answers") && questionNode.get("answers").isArray()) {
                        for (JsonNode a : questionNode.get("answers")) {
                            Long aid = getLong(a, "answer_id");
                            if (aid != null) answerIdsList.add(aid);

                            if (a.has("comments") && a.get("comments").isArray()) {
                                for (JsonNode ac : a.get("comments")) {
                                    Long cid = getLong(ac, "comment_id");
                                    if (cid != null) aCommentIdsList.add(cid);
                                }
                            }
                        }
                    }

                    psT.setLong(1, questionId);
                    if (!answerIdsList.isEmpty()) {
                        Long[] arr = answerIdsList.toArray(new Long[0]);
                        psT.setArray(2, conn.createArrayOf("bigint", arr));
                    } else {
                        psT.setNull(2, Types.ARRAY);
                    }
                    if (!qCommentIdsList.isEmpty()) {
                        Long[] arr = qCommentIdsList.toArray(new Long[0]);
                        psT.setArray(3, conn.createArrayOf("bigint", arr));
                    } else {
                        psT.setNull(3, Types.ARRAY);
                    }
                    if (!aCommentIdsList.isEmpty()) {
                        Long[] arr = aCommentIdsList.toArray(new Long[0]);
                        psT.setArray(4, conn.createArrayOf("bigint", arr));
                    } else {
                        psT.setNull(4, Types.ARRAY);
                    }
                    psT.addBatch();

                    if (questionNode.has("answers") && questionNode.get("answers").isArray()) {
                        for (JsonNode a : questionNode.get("answers")) {
                            Long aId = getLong(a, "answer_id");
                            if (aId == null) continue;
                            Long qid = getLong(a, "question_id");
                            if (qid == null) qid = questionId;
                            Boolean isAccepted = getBoolean(a, "is_accepted");
                            Timestamp comOwned = epochToTs(getLong(a, "community_owned_date"));
                            Integer aScore = getInt(a, "score");
                            Timestamp aLastActivity = epochToTs(getLong(a, "last_activity_date"));
                            Timestamp aLastEdit = epochToTs(getLong(a, "last_edit_date"));
                            Timestamp aCreation = epochToTs(getLong(a, "creation_date"));
                            String aBody = getString(a, "body");
                            Integer answerOwnerRep = getOwnerReputation(a);

                            psA.setLong(1, aId);
                            if (qid != null) psA.setLong(2, qid); else psA.setNull(2, Types.BIGINT);
                            if (isAccepted != null) psA.setBoolean(3, isAccepted); else psA.setNull(3, Types.BOOLEAN);
                            if (comOwned != null) psA.setTimestamp(4, comOwned); else psA.setNull(4, Types.TIMESTAMP);
                            if (aScore != null) psA.setInt(5, aScore); else psA.setNull(5, Types.INTEGER);
                            if (aLastActivity != null) psA.setTimestamp(6, aLastActivity); else psA.setNull(6, Types.TIMESTAMP);
                            if (aLastEdit != null) psA.setTimestamp(7, aLastEdit); else psA.setNull(7, Types.TIMESTAMP);
                            if (aCreation != null) psA.setTimestamp(8, aCreation); else psA.setNull(8, Types.TIMESTAMP);
                            if (aBody != null) psA.setString(9, aBody); else psA.setNull(9, Types.VARCHAR);
                            if (answerOwnerRep != null) psA.setInt(10, answerOwnerRep); else psA.setNull(10, Types.INTEGER);
                            psA.addBatch();

                            if (a.has("comments") && a.get("comments").isArray()) {
                                for (JsonNode cc : a.get("comments")) {
                                    Long cid = getLong(cc, "comment_id");
                                    if (cid == null) continue;
                                    boolean edited = cc.has("edited") && cc.get("edited").asBoolean(false);
                                    Integer cScore = getInt(cc, "score");
                                    Timestamp cCreation = epochToTs(getLong(cc, "creation_date"));
                                    String cBody = getString(cc, "body");
                                    Integer commentOwnerRep = getOwnerReputation(cc);

                                    psC.setLong(1, cid);
                                    psC.setLong(2, aId);
                                    psC.setString(3, "answer");
                                    psC.setBoolean(4, edited);
                                    if (cScore != null) psC.setInt(5, cScore); else psC.setNull(5, Types.INTEGER);
                                    if (cCreation != null) psC.setTimestamp(6, cCreation); else psC.setNull(6, Types.TIMESTAMP);
                                    if (cBody != null) psC.setString(7, cBody); else psC.setNull(7, Types.VARCHAR);
                                    if (commentOwnerRep != null) psC.setInt(8, commentOwnerRep); else psC.setNull(8, Types.INTEGER);
                                    psC.addBatch();
                                }
                            }
                        }
                    }

                    if (questionNode.has("comments") && questionNode.get("comments").isArray()) {
                        for (JsonNode qc : questionNode.get("comments")) {
                            Long cid = getLong(qc, "comment_id");
                            if (cid == null) continue;
                            Long postId = getLong(qc, "post_id");
                            boolean edited = qc.has("edited") && qc.get("edited").asBoolean(false);
                            Integer cScore = getInt(qc, "score");
                            Timestamp cCreation = epochToTs(getLong(qc, "creation_date"));
                            String cBody = getString(qc, "body");
                            Integer commentOwnerRep = getOwnerReputation(qc);

                            psC.setLong(1, cid);
                            if (postId != null) psC.setLong(2, postId); else psC.setLong(2, questionId);
                            psC.setString(3, "question");
                            psC.setBoolean(4, edited);
                            if (cScore != null) psC.setInt(5, cScore); else psC.setNull(5, Types.INTEGER);
                            if (cCreation != null) psC.setTimestamp(6, cCreation); else psC.setNull(6, Types.TIMESTAMP);
                            if (cBody != null) psC.setString(7, cBody); else psC.setNull(7, Types.VARCHAR);
                            if (commentOwnerRep != null) psC.setInt(8, commentOwnerRep); else psC.setNull(8, Types.INTEGER);
                            psC.addBatch();
                        }
                    }

                    count++;
                    if (count % BATCH_SIZE == 0) {
                        psQ.executeBatch();
                        psT.executeBatch();
                        psA.executeBatch();
                        psC.executeBatch();
                        conn.commit();
                        System.out.println("Committed " + count + " questions...");
                    }
                }

                psQ.executeBatch();
                psT.executeBatch();
                psA.executeBatch();
                psC.executeBatch();
                conn.commit();
                System.out.println("Finished inserting " + (root.size()) + " entries.");
            }
        }
    }

    private static Long getLong(JsonNode n, String key) {
        if (n == null || !n.has(key) || n.get(key).isNull()) return null;
        try {
            return n.get(key).asLong();
        } catch (Exception e) {
            return null;
        }
    }

    private static Integer getInt(JsonNode n, String key) {
        if (n == null || !n.has(key) || n.get(key).isNull()) return null;
        try {
            return n.get(key).asInt();
        } catch (Exception e) {
            return null;
        }
    }

    private static Boolean getBoolean(JsonNode n, String key) {
        if (n == null || !n.has(key) || n.get(key).isNull()) return null;
        try {
            return n.get(key).asBoolean();
        } catch (Exception e) {
            return null;
        }
    }

    private static String getString(JsonNode n, String key) {
        if (n == null || !n.has(key) || n.get(key).isNull()) return null;
        return n.get(key).asText(null);
    }

    private static Timestamp epochToTs(Long epochSeconds) {
        if (epochSeconds == null) return null;
        return new Timestamp(epochSeconds * 1000L);
    }

    private static Integer getOwnerReputation(JsonNode node) {
        if (node == null) return null;
        JsonNode owner = node.get("owner");
        if (owner == null || owner.isNull()) return null;
        JsonNode rep = owner.get("reputation");
        if (rep == null || rep.isNull()) return null;
        try {
            return rep.asInt();
        } catch (Exception e) {
            return null;
        }
    }
}
