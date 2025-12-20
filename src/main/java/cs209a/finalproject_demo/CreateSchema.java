package cs209a.finalproject_demo;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

public class CreateSchema {
    public static void main(String[] args) {
        String jdbcUrl = "jdbc:postgresql://localhost:5432/postgres";
        String dbUser  = "postgres";
        String dbPass  = "postgres";

        try {
            Class.forName("org.postgresql.Driver");
        } catch (ClassNotFoundException e) {
            System.err.println("Postgres JDBC driver not found. Make sure dependency is on classpath.");       }

        String[] sqls = new String[] {
                // threads table
                "CREATE TABLE IF NOT EXISTS threads (" +
                        "  question_id BIGINT PRIMARY KEY," +
                        "  answer_ids BIGINT[]," +
                        "  question_comment_ids BIGINT[]," +
                        "  answer_comment_ids BIGINT[]" +
                        ")",

                // questions table
                "CREATE TABLE IF NOT EXISTS questions (" +
                        "  question_id BIGINT PRIMARY KEY," +
                        "  tags TEXT[]," +
                        "  is_answered BOOLEAN," +
                        "  view_count INTEGER," +
                        "  answer_count INTEGER," +
                        "  score INTEGER," +
                        "  last_activity_date TIMESTAMP," +
                        "  creation_date TIMESTAMP," +
                        "  last_edit_date TIMESTAMP," +
                        "  link TEXT," +
                        "  title TEXT," +
                        "  body_content TEXT," +
                        "  owner_reputation INTEGER," +
                        "  accepted_answer_id BIGINT" +
                        ")",

                // answers table
                "CREATE TABLE IF NOT EXISTS answers (" +
                        "  answer_id BIGINT PRIMARY KEY," +
                        "  question_id BIGINT NOT NULL," +
                        "  is_accepted BOOLEAN," +
                        "  community_owned_date TIMESTAMP," +
                        "  score INTEGER," +
                        "  last_activity_date TIMESTAMP," +
                        "  last_edit_date TIMESTAMP," +
                        "  creation_date TIMESTAMP," +
                        "  body_content TEXT," +
                        "  owner_reputation INTEGER" +
                        ")",

                // comments table
                "CREATE TABLE IF NOT EXISTS comments (" +
                        "  comment_id BIGINT PRIMARY KEY," +
                        "  post_id BIGINT," +
                        "  post_type TEXT," +
                        "  edited BOOLEAN," +
                        "  score INTEGER," +
                        "  creation_date TIMESTAMP," +
                        "  body_content TEXT," +
                        "  owner_reputation INTEGER" +
                        ")",
        };

        try (Connection conn = DriverManager.getConnection(jdbcUrl, dbUser, dbPass)) {
            System.out.println("Connected to DB.");
            try (Statement st = conn.createStatement()) {
                for (String s : sqls) {
                    try {
                        st.execute(s);
                        System.out.println("Executed SQL: " + firstLine(s));
                    } catch (SQLException e) {
                        System.err.println("SQL failed: " + firstLine(s));
                        System.err.println(" -> " + e.getMessage());
                    }
                }
            }
            System.out.println("Schema creation finished.");
        } catch (SQLException e) {
            System.err.println("Database error: " + e.getMessage());
            e.printStackTrace(System.err);
            System.exit(1);
        }
    }

    private static String firstLine(String s) {
        String t = s.trim();
        int idx = t.indexOf('\n');
        if (idx > 0) return t.substring(0, Math.min(80, idx));
        return t;
    }
}
