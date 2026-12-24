package org.Cry_Legende.sHEntretien;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.core.LoggerContext;
import org.bukkit.Bukkit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** L'écoute posée sur un vrai log4j : ce qu'elle retient, ce qu'elle laisse passer. */
class EcouteConsoleTest {

    private final BlockingQueue<LigneConsole> file = new ArrayBlockingQueue<>(4);
    private final EcouteConsole ecoute = new EcouteConsole(file, -1, List.of("SH", "EliteGenerator"));
    private final Logger shguide = LogManager.getLogger("SHGuide");
    private final Logger autre = LogManager.getLogger("AuthMe");

    @BeforeEach
    void poser() {
        LoggerContext contexte = (LoggerContext) LogManager.getContext(Bukkit.class.getClassLoader(), false);
        contexte.getConfiguration().getRootLogger().setLevel(Level.INFO);
        contexte.updateLoggers();
        ecoute.poser();
    }

    @AfterEach
    void retirer() {
        ecoute.retirer();
    }

    private List<String> lues() {
        List<LigneConsole> lignes = new ArrayList<>();
        file.drainTo(lignes);
        return lignes.stream().map(LigneConsole::message).toList();
    }

    @Test
    @DisplayName("les erreurs, les exceptions et les avertissements de nos plugins, rien d'autre")
    void ceQuiEstRetenu() {
        shguide.info("info");
        shguide.info("info avec exception", new IllegalStateException());
        shguide.warn("avertissement de {}", "chez nous");
        autre.warn("avertissement d'un autre");
        autre.warn("avertissement avec exception", new IllegalStateException("x"));
        assertEquals(List.of("avertissement de chez nous", "avertissement avec exception"), lues());
        autre.error("erreur");
        autre.fatal("fatale");
        assertEquals(List.of("erreur", "fatale"), lues());
    }

    @Test
    @DisplayName("la ligne garde son fil, son niveau, son journal et son exception")
    void detail() {
        Exception e = new IllegalStateException("x");
        autre.error("ratée", e);
        LigneConsole l = file.poll();
        assertSame(e, l.erreur());
        assertEquals("[" + Thread.currentThread().getName() + "/ERROR]: [AuthMe] ratée\njava.lang.IllegalStateException: x", l.brute());
    }

    @Test
    @DisplayName("les lignes du fil de l'alerte ne sont jamais retenues")
    void jamaisDeCercle() {
        EcouteConsole duFil = new EcouteConsole(file, Thread.currentThread().threadId(), List.of("SH"));
        ecoute.retirer();
        duFil.poser();
        try {
            shguide.error("écrite par l'alerte elle-même");
            assertEquals(List.of(), lues());
        } finally {
            duFil.retirer();
        }
    }

    @Test
    @DisplayName("file pleine : la ligne est comptée, celui qui écrit n'attend pas")
    void filePleine() {
        for (int i = 0; i < 10; i++) {
            autre.error("erreur " + i);
        }
        assertEquals(4, lues().size());
        assertEquals(10, ecoute.lues());
        assertEquals(6, ecoute.perdues());
    }

    @Test
    @DisplayName("une ligne géante est coupée avant d'attendre dans la file : ni mémoire remplie, ni lecture sans fin")
    void ligneGeante() {
        ecoute.append(org.apache.logging.log4j.core.impl.Log4jLogEvent.newBuilder().setLoggerName("AuthMe").setLevel(Level.ERROR).setThreadName("x")
                .setMessage(new org.apache.logging.log4j.message.SimpleMessage("x".repeat(500_000))).build());
        LigneConsole l = file.poll();
        assertTrue(l.message().length() <= EcouteConsole.LIGNE_MAX, "gardés : " + l.message().length());
        ReglagesPannes r = ReglagesPannes.lire(org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(new java.io.InputStreamReader(
                EcouteConsoleTest.class.getResourceAsStream("/config.yml"), java.nio.charset.StandardCharsets.UTF_8)), m -> { });
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(5), () -> r.ignore(l));
    }

    @Test
    @DisplayName("posée deux fois, une ligne n'est lue qu'une fois ; retirée, elle ne lit plus rien")
    void poseEtRetrait() {
        ecoute.poser();
        autre.error("une fois");
        assertEquals(1, lues().size());
        ecoute.retirer();
        autre.error("plus rien");
        assertTrue(file.isEmpty());
        ecoute.poser();
        autre.error("de nouveau");
        assertEquals(List.of("de nouveau"), lues());
    }
}
