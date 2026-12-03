package lunea;

import java.sql.*;

/** Connexion par rôle : l'application n'utilise JAMAIS root ni le propriétaire des tables. */
public final class Db {
    public enum Role {
        client, gestionnaire, admin;
        public static Role parse(String s) {
            if (s == null) return null;
            try { return valueOf(s.toLowerCase()); } catch (IllegalArgumentException e) { return null; }
        }
    }
    static final String URL = env("DB_URL",
        "jdbc:mysql://localhost:3306/boutique_en_ligne?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Europe/Paris");

    public static String env(String k, String d) { String v = System.getenv(k); return v == null ? d : v; }

    public static Connection open(Role r) throws SQLException {
        String user = switch (r) { case client -> "client1"; case gestionnaire -> "gestionnaire1"; case admin -> "admin1"; };
        return DriverManager.getConnection(URL, user, env("DB_PWD", "1234"));
    }
}
