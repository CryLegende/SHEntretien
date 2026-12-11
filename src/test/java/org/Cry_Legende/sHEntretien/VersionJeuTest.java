package org.Cry_Legende.sHEntretien;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VersionJeuTest {

    @Test
    @DisplayName("une version de jeu se lit avec ou sans correctif, et avec du texte autour")
    void versionDeJeu() {
        assertEquals("26.4", VersionJeu.depuisJeu("26.4").ligne());
        assertEquals("26.4", VersionJeu.depuisJeu("26.4.1").ligne());
        assertEquals(1, VersionJeu.depuisJeu("26.4.1").troisieme());
        assertEquals("26.4", VersionJeu.depuisJeu("26.4-rc1").ligne());
        assertEquals("26.4", VersionJeu.depuisJeu("DivineMC 26.4 (build 108)").ligne());
        assertEquals("1.21", VersionJeu.depuisJeu("1.21.8").ligne());
        assertNull(VersionJeu.depuisJeu("snapshot"));
        assertNull(VersionJeu.depuisJeu(null));
    }

    @Test
    @DisplayName("les deux formes de nom de module sont lues, et rien d'autre")
    void nomsDeModule() {
        assertEquals("26.3", VersionJeu.depuisModule("v26_3").ligne());
        assertEquals("26.3", VersionJeu.depuisModule("26_3").ligne());
        assertEquals("v26_3", VersionJeu.depuisModule("26_3").texte());
        assertEquals("1.21", VersionJeu.depuisModule("v1_21_R3").ligne());
        assertEquals(3, VersionJeu.depuisModule("v1_21_R3").troisieme());
        // un paquet du plugin lui-même ne doit pas passer pour un module
        assertNull(VersionJeu.depuisModule("v2_0"));
        assertNull(VersionJeu.depuisModule("v1_21"));
        assertNull(VersionJeu.depuisModule("v26_3_R1"));
        assertNull(VersionJeu.depuisModule("version_1"));
        assertNull(VersionJeu.depuisModule("nms"));
        assertNull(VersionJeu.depuisModule("org"));
        assertNull(VersionJeu.depuisModule(null));
    }

    @Test
    @DisplayName("une version d'année future est un module valable, pour que rien ne soit à changer")
    void anneeFuture() {
        assertNotNull(VersionJeu.depuisModule("v27_1"));
        assertNotNull(VersionJeu.depuisModule("v30_12"));
        assertEquals("27.1", VersionJeu.depuisModule("v27_1").ligne());
    }

    @Test
    @DisplayName("un paquet de passage de version dit jusqu'où le plugin sait aller")
    void passerelles() {
        // ViaVersion monte, ViaBackwards descend : les deux donnent la version la plus haute
        assertEquals("26.4", VersionJeu.depuisPasserelle("v26_3to26_4").ligne());
        assertEquals("26.3", VersionJeu.depuisPasserelle("v26_3to26_2").ligne());
        assertEquals("26.1", VersionJeu.depuisPasserelle("v26_1to1_21_11").ligne());
        assertEquals("1.21", VersionJeu.depuisPasserelle("v1_21_5to1_21_4").ligne());
        assertEquals("1.21", VersionJeu.depuisPasserelle("v1_21to1_20_5").ligne());
        assertEquals("1.9", VersionJeu.depuisPasserelle("v1_9_3to1_9_1").ligne());
        assertNull(VersionJeu.depuisPasserelle("v26_3"));
        assertNull(VersionJeu.depuisPasserelle("protocols"));
        assertNull(VersionJeu.depuisPasserelle("v2_0to3_0"));
        assertNull(VersionJeu.depuisPasserelle(null));
    }

    @Test
    @DisplayName("un correctif reste de la même ligne, une mineure différente non")
    void memeLigne() {
        VersionJeu cible = VersionJeu.depuisJeu("26.4.1");
        assertTrue(VersionJeu.depuisModule("v26_4").memeLigne(cible));
        assertFalse(VersionJeu.depuisModule("v26_3").memeLigne(cible));
        assertFalse(VersionJeu.depuisModule("v1_21_R3").memeLigne(cible));
        assertFalse(VersionJeu.depuisModule("v26_4").memeLigne(null));
    }

    @Test
    @DisplayName("les modules se classent du plus ancien au plus récent")
    void classement() {
        assertTrue(VersionJeu.depuisModule("v26_3").compareTo(VersionJeu.depuisModule("v26_4")) < 0);
        assertTrue(VersionJeu.depuisModule("v1_21_R3").compareTo(VersionJeu.depuisModule("v26_1")) < 0);
        assertTrue(VersionJeu.depuisModule("v1_21_R1").compareTo(VersionJeu.depuisModule("v1_21_R7")) < 0);
        assertEquals(0, VersionJeu.depuisModule("v26_3").compareTo(VersionJeu.depuisModule("26_3")));
    }
}
