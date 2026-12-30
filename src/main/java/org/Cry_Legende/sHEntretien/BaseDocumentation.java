package org.Cry_Legende.sHEntretien;

import org.Cry_Legende.sHEntretien.catalogue.Documentation;
import org.bukkit.configuration.ConfigurationSection;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * Les pages de la documentation du staff, lues dans la base du site quand l'une d'elles a changé. La connexion s'ouvre pour une lecture puis
 * se ferme, avec des délais courts : base arrêtée, le catalogue garde ce qu'il avait.
 */
final class BaseDocumentation {

    private final String adresse;
    private final Properties acces = new Properties();
    private final String table;
    /** Nombre de pages et date de la dernière modification, à la dernière lecture. */
    private String vue = "";

    private BaseDocumentation(String adresse, String utilisateur, String motDePasse, String table) {
        this.adresse = adresse;
        this.table = table;
        acces.setProperty("user", utilisateur);
        acces.setProperty("password", motDePasse);
        acces.setProperty("connectTimeout", "3000");
        acces.setProperty("socketTimeout", "10000");
    }

    /** Null si la section ne nomme pas de base. */
    static BaseDocumentation depuis(ConfigurationSection s) {
        String base = s == null ? "" : s.getString("base", "").strip();
        if (base.isEmpty()) {
            return null;
        }
        return new BaseDocumentation("jdbc:mysql://" + s.getString("hote", "localhost") + ":" + s.getInt("port", 3306) + "/" + base, s.getString("utilisateur", ""),
                s.getString("mot-de-passe", ""), s.getString("table", "skyhanddocs_pages").replaceAll("[^A-Za-z0-9_]", ""));
    }

    /** @return les pages, ou null si aucune n'a changé depuis la dernière fois */
    Documentation lire() throws SQLException {
        try {
            Class.forName("com.mysql.cj.jdbc.Driver");
        } catch (ClassNotFoundException e) {
            throw new SQLException("pilote MySQL absent du serveur");
        }
        try (Connection c = DriverManager.getConnection(adresse, acces); Statement s = c.createStatement()) {
            String marque;
            try (ResultSet r = s.executeQuery("SELECT CONCAT(COUNT(*), ' ', MAX(updated_at)) FROM " + table)) {
                marque = r.next() ? String.valueOf(r.getString(1)) : "";
            }
            if (marque.equals(vue)) {
                return null;
            }
            List<Documentation.Page> pages = new ArrayList<>();
            // une page de plugin donne l'adresse de son dépôt
            try (ResultSet r = s.executeQuery("SELECT slug, title, summary, content, repository IS NOT NULL AND repository <> '' FROM " + table + " ORDER BY slug")) {
                while (r.next()) {
                    pages.add(new Documentation.Page(r.getString(1), nn(r.getString(2)), nn(r.getString(3)), nn(r.getString(4)).replace("\r\n", "\n"), r.getBoolean(5)));
                }
            }
            vue = marque;
            return new Documentation(pages);
        }
    }

    private static String nn(String t) {
        return t == null ? "" : t;
    }
}
