package org.Cry_Legende.sHEntretien;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Seuls les dépôts automatiques (sans joueur) plus vieux que le délai partent du journal de la banque des îles. */
class PurgeBanqueTest {

    static final long HEURE = 3_600_000L;
    static final long MAINTENANT = 1_800_000_000_000L;

    static Path base(Path dossier) throws SQLException {
        Path base = dossier.resolve("database.db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + base); Statement s = c.createStatement()) {
            // le schéma de SuperiorSkyblock2
            s.execute("CREATE TABLE bank_transactions (island VARCHAR(36),player VARCHAR(36),bank_action TEXT,position INTEGER,"
                    + "time BIGINT,failure_reason TEXT,amount TEXT)");
        }
        return base;
    }

    static void ligne(Path base, String joueur, String action, long heuresAvant, String montant) throws SQLException {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + base);
             PreparedStatement p = c.prepareStatement("INSERT INTO bank_transactions VALUES ('ile', ?, ?, 0, ?, '', ?)")) {
            p.setString(1, joueur);
            p.setString(2, action);
            p.setLong(3, MAINTENANT - heuresAvant * HEURE);
            p.setString(4, montant);
            p.executeUpdate();
        }
    }

    static List<String> restes(Path base) throws SQLException {
        List<String> restes = new ArrayList<>();
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + base); Statement s = c.createStatement();
             ResultSet r = s.executeQuery("SELECT amount FROM bank_transactions ORDER BY amount")) {
            while (r.next()) {
                restes.add(r.getString(1));
            }
        }
        return restes;
    }

    @Test
    void seulsLesDepotsAutomatiquesAnciensPartent(@TempDir Path dossier) throws SQLException {
        Path base = base(dossier);
        ligne(base, "", "DEPOSIT_COMPLETED", 30, "a-auto-vieux");
        ligne(base, null, "DEPOSIT_COMPLETED", 48, "b-auto-vieux-null");
        ligne(base, "", "DEPOSIT_COMPLETED", 2, "c-auto-recent");
        ligne(base, "f0e1d2c3-0000-0000-0000-000000000001", "DEPOSIT_COMPLETED", 30, "d-joueur-vieux");
        ligne(base, "", "WITHDRAW_COMPLETED", 30, "e-retrait-vieux");

        PurgeBanque.Resultat resultat = PurgeBanque.purger(base, 24, 15, MAINTENANT);

        assertEquals(2, resultat.lignes());
        assertNull(resultat.arret());
        assertEquals(List.of("c-auto-recent", "d-joueur-vieux", "e-retrait-vieux"), restes(base));
    }

    @Test
    void uneSecondePurgeNEfacePlusRien(@TempDir Path dossier) throws SQLException {
        Path base = base(dossier);
        ligne(base, "", "DEPOSIT_COMPLETED", 30, "auto");
        PurgeBanque.purger(base, 24, 15, MAINTENANT);
        assertEquals(0, PurgeBanque.purger(base, 24, 15, MAINTENANT).lignes());
    }

    @Test
    void uneBaseAbsenteNeCreeRien(@TempDir Path dossier) {
        assertThrows(SQLException.class, () -> PurgeBanque.purger(dossier.resolve("absente.db"), 24, 15, MAINTENANT));
        assertEquals(false, dossier.resolve("absente.db").toFile().exists());
    }
}
