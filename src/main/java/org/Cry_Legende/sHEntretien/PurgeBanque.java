package org.Cry_Legende.sHEntretien;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Purge du journal de la banque des îles de SuperiorSkyblock2 : les dépôts automatiques (sans joueur, en pratique les
 * ventes des coffres en mode île, plusieurs milliers par jour) plus vieux que le délai gardé. Les dépôts et retraits des
 * joueurs ne sont jamais touchés.
 * <p>
 * SuperiorSkyblock2 garde sa base SQLite ouverte tant qu'il tourne, et y écrire en même temps pourrait faire échouer une
 * de ses sauvegardes : la purge se fait seulement au démarrage, avant qu'il ne l'ouvre (SHEntretien est chargé avant lui).
 * Lots de 50 000 lignes, abandon au premier verrou ou au temps maximal ; ce qui reste attend le démarrage suivant.
 */
final class PurgeBanque {

    /** Ce que fait une purge : les lignes effacées, le temps pris, et pourquoi elle s'est arrêtée avant la fin. */
    record Resultat(int lignes, long millis, String arret) {
    }

    private static final String EFFACER = "DELETE FROM bank_transactions WHERE rowid IN (SELECT rowid FROM bank_transactions"
            + " WHERE (player IS NULL OR player = '') AND bank_action = 'DEPOSIT_COMPLETED' AND time < ? LIMIT 50000)";

    private PurgeBanque() {
    }

    /**
     * Efface les dépôts automatiques d'avant {@code maintenant - garderHeures}.
     *
     * @param secondesMax temps au-delà duquel aucun nouveau lot n'est lancé
     */
    static Resultat purger(Path base, int garderHeures, int secondesMax, long maintenant) throws SQLException {
        if (!Files.isRegularFile(base)) {
            throw new SQLException("base introuvable : " + base);
        }
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException e) {
            throw new SQLException("pilote SQLite absent du serveur");
        }
        long coupure = maintenant - garderHeures * 3_600_000L;
        long debut = System.currentTimeMillis();
        int total = 0;
        try (Connection connexion = DriverManager.getConnection("jdbc:sqlite:" + base.toAbsolutePath())) {
            try (Statement reglage = connexion.createStatement()) {
                // une base tenue par quelqu'un d'autre : rien n'est attendu, la purge s'arrête
                reglage.execute("PRAGMA busy_timeout = 0");
            }
            connexion.setAutoCommit(false);
            try (PreparedStatement effacer = connexion.prepareStatement(EFFACER)) {
                while (System.currentTimeMillis() - debut < secondesMax * 1000L) {
                    effacer.setLong(1, coupure);
                    int lignes = effacer.executeUpdate();
                    connexion.commit();
                    total += lignes;
                    if (lignes == 0) {
                        return new Resultat(total, System.currentTimeMillis() - debut, null);
                    }
                }
                return new Resultat(total, System.currentTimeMillis() - debut, "temps maximal atteint");
            } catch (SQLException e) {
                connexion.rollback();
                return new Resultat(total, System.currentTimeMillis() - debut, e.getMessage());
            }
        }
    }
}
