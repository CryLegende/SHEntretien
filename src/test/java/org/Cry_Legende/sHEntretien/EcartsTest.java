package org.Cry_Legende.sHEntretien;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ce qui part sur Discord et ce qui reste dans la liste, avec des lignes prises dans les journaux d'Opale (22 au 27/12). */
class EcartsTest {

    private static final long T0 = 1_800_000_000_000L;
    private static final long MINUTE = 60_000;

    private static final Ecarts.Moment COMMANDE = new Ecarts.Moment(true, false, false);
    private static final Ecarts.Moment ARRET = new Ecarts.Moment(false, true, false);
    private static final Ecarts.Moment RECHARGEMENT = new Ecarts.Moment(false, false, true);

    private static ReglagesPannes reglages() {
        YamlConfiguration c = YamlConfiguration.loadConfiguration(new InputStreamReader(
                EcartsTest.class.getResourceAsStream("/config.yml"), StandardCharsets.UTF_8));
        c.set("pannes.apprentissage-heures", 0);
        return ReglagesPannes.lire(c, m -> {
            throw new AssertionError(m);
        });
    }

    private static String raison(String journal, String message, Throwable erreur, Ecarts.Moment moment) {
        return Ecarts.raison(new LigneConsole("Server thread", "ERROR", journal, message, erreur, moment), reglages());
    }

    private static StackTraceElement cadre(String classe, String methode) {
        return new StackTraceElement(classe, methode, null, 1);
    }

    private static final StackTraceElement PERFORM = cadre("net.minecraft.commands.Commands", "performCommand");

    @Test
    @DisplayName("commande tapée : la console toujours, un joueur seulement s'il est de l'équipe, un plugin jamais")
    void quiATape() {
        StackTraceElement[] console = {PERFORM, cadre("net.minecraft.server.dedicated.DedicatedServer", "handleConsoleInputs")};
        StackTraceElement[] rcon = {PERFORM, cadre("net.minecraft.server.dedicated.DedicatedServer", "lambda$runCommand$3")};
        StackTraceElement[] joueur = {PERFORM, cadre("net.minecraft.server.network.ServerGamePacketListenerImpl", "performUnsignedChatCommand")};
        StackTraceElement[] plugin = {PERFORM, cadre("org.bukkit.craftbukkit.CraftServer", "dispatchCommand"),
                cadre("org.Cry_Legende.sHCron.core.CronEngine", "run")};
        StackTraceElement[] clic = {cadre("net.minecraft.server.network.ServerGamePacketListenerImpl", "handleContainerClick")};
        assertTrue(Ecarts.tapee(console, false));
        assertTrue(Ecarts.tapee(rcon, false));
        assertTrue(Ecarts.tapee(joueur, true));
        assertFalse(Ecarts.tapee(joueur, false));
        assertFalse(Ecarts.tapee(plugin, true));
        assertFalse(Ecarts.tapee(clic, true));
    }

    @Test
    @DisplayName("restent sans carte : /papi à la console, l'arrêt normal, les restes d'un rechargement")
    void neFaitPasDeCarte() {
        assertEquals(Ecarts.COMMANDE, raison("", "Command exception: /papi parse DTrips %vault_prefix%",
                new RuntimeException("A Vault API request has been made on the main server thread"), COMMANDE));
        assertEquals(Ecarts.ARRET, raison("", "Could not pass event PluginDisableEvent to FancyNpcs v2.12.1+385",
                new RejectedExecutionException(), ARRET));
        assertEquals(Ecarts.ARRET, raison("", "Error occurred while disabling LuckPerms v5.5.95", new RejectedExecutionException(), ARRET));
        assertEquals(Ecarts.ARRET, raison("", "Could not pass event", new RuntimeException(new IllegalStateException("zip file closed")), ARRET));
        assertEquals(Ecarts.RECHARGEMENT, raison("SHGuide", "Task #12 generated an exception",
                new IllegalStateException("zip file closed"), RECHARGEMENT));
        assertEquals(Ecarts.CONNU, raison("spark", "Exception occurred whilst executing a spark command",
                new IllegalStateException("Could not find VMThread bridge. Unsupported JVM?"), Ecarts.Moment.ORDINAIRE));
    }

    @Test
    @DisplayName("partent toujours : une panne en jeu, une sauvegarde ratée à l'arrêt, un plugin qui ne démarre pas")
    void faitUneCarte() {
        for (Ecarts.Moment m : List.of(Ecarts.Moment.ORDINAIRE, ARRET, RECHARGEMENT)) {
            assertEquals("", raison("", "Could not pass event PlayerInteractEvent to SHCrates v1.23.1", new NullPointerException(), m));
            assertEquals("", raison("SuperiorSkyblock2", "An unexpected error occurred while saving database:", null, m));
            assertEquals("", raison("SHCasino", "pool de la base pas fermé en 3 s, la base ne répond pas", null, m));
        }
        assertEquals("", raison("SHCron", "Tâche \"redemarrage\" : commande inconnue sur ce serveur, \"kickall &b...\"", null,
                Ecarts.Moment.ORDINAIRE));
        assertEquals("", raison("", "Could not pass event PlayerInteractEvent to SHCrates v1.23.1",
                new RejectedExecutionException(), Ecarts.Moment.ORDINAIRE), "les motifs d'arrêt ne comptent pas en jeu");
        assertEquals("", raison("", "Error occurred while enabling SHGuide v2.5.0 (Is it up to date?)", new NullPointerException(), COMMANDE));
        assertEquals("", raison("", "Could not load 'plugins/SHGuide.jar' in folder 'plugins'", new RuntimeException(), COMMANDE));
    }

    private static LecteurPannes.Lecture lecture() {
        LigneConsole l = new LigneConsole("Server thread", "ERROR", "", "Could not pass event PlayerInteractEvent to SHGuide v2.5.0", null);
        return new LecteurPannes(x -> false, x -> true).lire(l, new LecteurPannes.Plugins(Map.of(), Map.of(), "26.4"));
    }

    @Test
    @DisplayName("une erreur écartée reste dans la liste, même après un redémarrage, et part dès qu'un joueur la provoque")
    void rienNestPerdu() throws Exception {
        Pannes p = new Pannes(reglages(), T0);
        p.demarre(T0 - 60 * MINUTE);
        p.noter(lecture(), T0, Ecarts.COMMANDE);
        assertEquals(1, p.nombre());
        assertNull(p.aDire(T0 + 60 * MINUTE));
        Pannes relue = Pannes.lire(p.ecrire(), reglages(), T0 + 60 * MINUTE);
        relue.demarre(T0 - 60 * MINUTE);
        assertEquals(Ecarts.COMMANDE, relue.numero(1).ecartee);
        assertNull(relue.aDire(T0 + 90 * MINUTE));
        assertTrue(relue.noter(lecture(), T0 + 90 * MINUTE, ""));
        Pannes.Avis avis = relue.aDire(T0 + 92 * MINUTE);
        assertNotNull(avis);
        assertEquals(2, avis.nouvelles().get(0).nombre);
        relue.dit(avis, true, T0 + 92 * MINUTE);
        relue.noter(lecture(), T0 + 200 * MINUTE, Ecarts.ARRET);
        assertNull(relue.aDire(T0 + 300 * MINUTE), "déjà dite : un arrêt ne la redit pas");
        assertEquals("", relue.numero(1).ecartee);
    }

    private static final String AZLINK = "Failed to refresh vote data: com.azuriom.azlink.common.http.client.HttpStatusException: Unexpected HTTP error 502";

    @Test
    @DisplayName("un service extérieur muet un instant reste sans carte, une vraie panne de nos plugins ou de la base non")
    void servicesExterieurs() {
        assertEquals(Ecarts.PASSAGERE, raison("AzLink", AZLINK, null, Ecarts.Moment.ORDINAIRE));
        assertEquals(Ecarts.PASSAGERE, raison("SHSkins", "Textures illisibles", new RuntimeException(new java.net.SocketTimeoutException("Read timed out")),
                Ecarts.Moment.ORDINAIRE));
        assertEquals(Ecarts.PASSAGERE, raison("SHDiscord", "Liaison avec le bot perdue : fermée par le bot (code 1006). Nouvelles tentatives en "
                + "arrière-plan, sans autre message avant le rétablissement.", null, Ecarts.Moment.ORDINAIRE));
        assertEquals("", raison("SHMoney", "HikariPool-1 - Connection is not available, request timed out after 30000ms", null, Ecarts.Moment.ORDINAIRE));
        assertEquals("", raison("SHCrates", "Lot tokens500 : commande inconnue, elle n'a rien donné", null, Ecarts.Moment.ORDINAIRE));
        assertEquals("", raison("", "Error occurred while enabling AzLink v1.3.13", new RuntimeException("Unexpected HTTP error 502"),
                Ecarts.Moment.ORDINAIRE), "un plugin qui ne démarre pas part toujours");
    }

    private static Pannes memoire() {
        Pannes p = new Pannes(reglages(), T0);
        p.demarre(T0 - 60 * MINUTE);
        return p;
    }

    @Test
    @DisplayName("une erreur passagère part quand elle est arrivée à cinq minutes différentes en une heure, une seule fois")
    void passagereQuiInsiste() {
        Pannes p = memoire();
        for (int i = 0; i < 50; i++) {
            p.noter(lecture(), T0 + i * 100, Ecarts.PASSAGERE);
        }
        assertNull(p.aDire(T0 + 10 * MINUTE), "cinquante lignes dans la même minute ne font qu'une coupure");
        assertEquals(Ecarts.PASSAGERE, p.numero(1).ecartee);
        for (int i = 1; i <= 3; i++) {
            p.noter(lecture(), T0 + i * MINUTE, Ecarts.PASSAGERE);
        }
        assertNull(p.aDire(T0 + 10 * MINUTE));
        assertTrue(p.noter(lecture(), T0 + 4 * MINUTE, Ecarts.PASSAGERE));
        assertEquals("", p.numero(1).ecartee);
        Pannes.Avis avis = p.aDire(T0 + 10 * MINUTE);
        assertNotNull(avis);
        p.dit(avis, true, T0 + 10 * MINUTE);
        for (int i = 11; i < 40; i++) {
            p.noter(lecture(), T0 + i * MINUTE, Ecarts.PASSAGERE);
        }
        assertNull(p.aDire(T0 + 60 * MINUTE), "déjà dite");
    }

    @Test
    @DisplayName("une coupure par quart d'heure ou par jour ne fait jamais de carte")
    void passagereRare() {
        Pannes p = memoire();
        for (int i = 0; i < 40; i++) {
            p.noter(lecture(), T0 + i * 15 * MINUTE, Ecarts.PASSAGERE);
        }
        assertNull(p.aDire(T0 + 40 * 15 * MINUTE));
        assertEquals(40, p.numero(1).nombre);
    }
}
