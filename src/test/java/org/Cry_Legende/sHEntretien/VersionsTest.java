package org.Cry_Legende.sHEntretien;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VersionsTest {

    private static final long MO = 1024L * 1024L;

    /** Écrit un jar : chemin de l'entrée -> contenu. */
    private static void jar(Path fichier, Map<String, String> entrees) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(fichier))) {
            for (Map.Entry<String, String> entree : entrees.entrySet()) {
                zip.putNextEntry(new ZipEntry(entree.getKey()));
                zip.write(entree.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
    }

    /** Écrit un jar qui contient un autre jar, comme le font les plugins à modules. */
    private static void jarAvecJar(Path fichier, String yml, String nomInterne, String entreeInterne) throws IOException {
        ByteArrayOutputStream interne = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(interne)) {
            zip.putNextEntry(new ZipEntry(entreeInterne));
            zip.write(new byte[] {1, 2, 3});
            zip.closeEntry();
        }
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(fichier))) {
            zip.putNextEntry(new ZipEntry("plugin.yml"));
            zip.write(yml.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry(nomInterne));
            zip.write(interne.toByteArray());
            zip.closeEntry();
        }
    }

    private static String yml(String nom, String version) {
        return "name: " + nom + "\nversion: '" + version + "'\napi-version: '1.21'\nmain: x.Y\n";
    }

    @Test
    @DisplayName("un plugin sans code propre à une version est prêt pour n'importe quelle version")
    void sansModule(@TempDir Path dossier) throws IOException {
        jar(dossier.resolve("SHQuelqueChose.jar"), Map.of(
                "plugin.yml", yml("SHQuelqueChose", "1.0"),
                "org/Cry_Legende/sh/Main.class", "x"));
        Versions.Rapport rapport = Versions.analyser(dossier, VersionJeu.depuisJeu("26.4"),
                List.of(), List.of(), true, 16 * MO, 0L, List.of("SHQuelqueChose"));
        assertEquals(1, rapport.jars());
        assertTrue(rapport.aVerifier().isEmpty());
        assertTrue(rapport.eteints().isEmpty());
        assertNull(rapport.arret());
    }

    @Test
    @DisplayName("un plugin qui livre le module de la version visée est prêt, sinon il est à vérifier")
    void avecModules(@TempDir Path dossier) throws IOException {
        jar(dossier.resolve("Pret.jar"), Map.of(
                "plugin.yml", yml("Pret", "2.0"),
                "com/x/nms/v26_3/Handle.class", "x",
                "com/x/nms/v26_4/Handle.class", "x"));
        jar(dossier.resolve("AVerifier.jar"), Map.of(
                "plugin.yml", yml("AVerifier", "3.0"),
                "com/y/nms/v1_21_R3/Handle.class", "x",
                "com/y/nms/v26_3/Handle.class", "x"));
        Versions.Rapport rapport = Versions.analyser(dossier, VersionJeu.depuisJeu("26.4"),
                List.of(), List.of(), true, 16 * MO, 0L, List.of("Pret", "AVerifier"));
        assertEquals(2, rapport.jars());
        assertEquals(1, rapport.aVerifier().size());
        Versions.Jar jar = rapport.aVerifier().get(0);
        assertEquals("AVerifier", jar.nom());
        assertEquals("3.0", jar.version());
        assertEquals("v26_3", String.valueOf(jar.dernierModule()));
        assertEquals("v1_21_R3, v26_3", jar.modulesEnTexte());
    }

    @Test
    @DisplayName("un correctif de la version visée ne change pas le verdict")
    void correctifDeLaCible(@TempDir Path dossier) throws IOException {
        jar(dossier.resolve("Pret.jar"), Map.of(
                "plugin.yml", yml("Pret", "2.0"),
                "com/x/nms/v26_4/Handle.class", "x"));
        Versions.Rapport rapport = Versions.analyser(dossier, VersionJeu.depuisJeu("26.4.1"),
                List.of(), List.of(), true, 16 * MO, 0L, List.of("Pret"));
        assertTrue(rapport.aVerifier().isEmpty());
    }

    @Test
    @DisplayName("les modules rangés dans un jar interne sont trouvés, par le nom du jar comme par son contenu")
    void modulesDansUnJarInterne(@TempDir Path dossier) throws IOException {
        jarAvecJar(dossier.resolve("ParNom.jar"), yml("ParNom", "1.0"), "nms/v26_3.jar", "a/B.class");
        jarAvecJar(dossier.resolve("ParContenu.jar"), yml("ParContenu", "1.0"), "modules/nms.jar", "a/v26_3/B.class");
        Versions.Rapport rapport = Versions.analyser(dossier, VersionJeu.depuisJeu("26.4"),
                List.of(), List.of(), true, 16 * MO, 0L, List.of("ParNom", "ParContenu"));
        assertEquals(2, rapport.aVerifier().size());
        for (Versions.Jar jar : rapport.aVerifier()) {
            assertEquals("v26_3", String.valueOf(jar.dernierModule()), jar.nom());
        }
    }

    @Test
    @DisplayName("sans lecture des jars internes, le module caché dans leur contenu n'est pas vu")
    void jarsInternesCoupes(@TempDir Path dossier) throws IOException {
        jarAvecJar(dossier.resolve("ParContenu.jar"), yml("ParContenu", "1.0"), "modules/nms.jar", "a/v26_3/B.class");
        Versions.Rapport rapport = Versions.analyser(dossier, VersionJeu.depuisJeu("26.4"),
                List.of(), List.of(), false, 16 * MO, 0L, List.of("ParContenu"));
        assertTrue(rapport.aVerifier().isEmpty());
    }

    @Test
    @DisplayName("un plugin ignoré ne sort pas du rapport, par son nom ou par son fichier")
    void ignores(@TempDir Path dossier) throws IOException {
        jar(dossier.resolve("Vieux.jar"), Map.of(
                "plugin.yml", yml("Vieux", "1.0"), "a/v26_1/B.class", "x"));
        jar(dossier.resolve("Vieux2-1.0.jar"), Map.of(
                "plugin.yml", yml("Vieux2", "1.0"), "a/v26_1/B.class", "x"));
        Versions.Rapport parNom = Versions.analyser(dossier, VersionJeu.depuisJeu("26.4"),
                List.of("vieux", "Vieux2-1.0.jar"), List.of(), true, 16 * MO, 0L, List.of("Vieux", "Vieux2"));
        assertTrue(parNom.aVerifier().isEmpty());
        assertEquals(2, parNom.jars());
    }

    @Test
    @DisplayName("un plugin installé que le serveur n'a pas activé est signalé")
    void pluginEteint(@TempDir Path dossier) throws IOException {
        jar(dossier.resolve("Mort.jar"), Map.of("plugin.yml", yml("Mort", "1.0")));
        Versions.Rapport rapport = Versions.analyser(dossier, VersionJeu.depuisJeu("26.4"),
                List.of(), List.of(), true, 16 * MO, 0L, List.of());
        assertEquals(List.of("Mort"), rapport.eteints());
    }

    @Test
    @DisplayName("un jar illisible ou sans plugin.yml ne fait pas échouer la lecture")
    void jarIllisible(@TempDir Path dossier) throws IOException {
        Files.writeString(dossier.resolve("Casse.jar"), "ceci n'est pas un zip");
        jar(dossier.resolve("SansYml.jar"), Map.of("a/B.class", "x"));
        Versions.Rapport rapport = Versions.analyser(dossier, VersionJeu.depuisJeu("26.4"),
                List.of(), List.of(), true, 16 * MO, 0L, List.of());
        assertEquals(2, rapport.jars());
        assertTrue(rapport.aVerifier().isEmpty());
        // un jar sans nom de plugin n'est pas un plugin : rien à dire de son activation
        assertTrue(rapport.eteints().isEmpty());
    }

    @Test
    @DisplayName("un dossier de plugins absent donne un bilan qui le dit, sans exception")
    void dossierAbsent(@TempDir Path dossier) {
        Versions.Rapport rapport = Versions.analyser(dossier.resolve("nulle-part"), VersionJeu.depuisJeu("26.4"),
                List.of(), List.of(), true, 16 * MO, 0L, List.of());
        assertEquals(0, rapport.jars());
        assertFalse(rapport.arret() == null);
    }

    @Test
    @DisplayName("les paquets de passage de version de la famille Via comptent comme des modules")
    void passerellesVia(@TempDir Path dossier) throws IOException {
        jar(dossier.resolve("ViaVersion.jar"), Map.of(
                "plugin.yml", yml("ViaVersion", "5.13.0-mc26.4-SNAPSHOT"),
                "com/viaversion/protocols/v26_2to26_3/Protocol.class", "x",
                "com/viaversion/protocols/v26_3to26_4/Protocol.class", "x"));
        jar(dossier.resolve("ViaBackwards.jar"), Map.of(
                "plugin.yml", yml("ViaBackwards", "5.12.4"),
                "com/viabackwards/protocols/v26_3to26_2/Protocol.class", "x"));
        Versions.Rapport rapport = Versions.analyser(dossier, VersionJeu.depuisJeu("26.4"),
                List.of(), List.of(), true, 16 * MO, 0L, List.of("ViaVersion", "ViaBackwards"));
        assertEquals(1, rapport.aVerifier().size());
        assertEquals("ViaBackwards", rapport.aVerifier().get(0).nom());
        assertEquals("v26_3", String.valueOf(rapport.aVerifier().get(0).dernierModule()));
    }

    @Test
    @DisplayName("un plugin sous surveillance sort du bilan même quand le jar ne montre rien")
    void sousSurveillance(@TempDir Path dossier) throws IOException {
        jar(dossier.resolve("ProtocolLib.jar"), Map.of(
                "plugin.yml", yml("ProtocolLib", "5.5.0"),
                "com/comphenix/protocol/ProtocolLib.class", "x"));
        Versions.Rapport sans = Versions.analyser(dossier, VersionJeu.depuisJeu("26.4"),
                List.of(), List.of(), true, 16 * MO, 0L, List.of("ProtocolLib"));
        assertTrue(sans.aVerifier().isEmpty());
        Versions.Rapport avec = Versions.analyser(dossier, VersionJeu.depuisJeu("26.4"),
                List.of(), List.of("protocollib"), true, 16 * MO, 0L, List.of("ProtocolLib"));
        assertEquals(1, avec.aVerifier().size());
        assertTrue(avec.aVerifier().get(0).surveille());
        assertTrue(avec.aVerifier().get(0).modules().isEmpty());
    }

    @Test
    @DisplayName("un plugin sous surveillance quitte le bilan dès que son code cite la version visée")
    void surveilleQuiCiteLaCible(@TempDir Path dossier) throws IOException {
        jar(dossier.resolve("ShopGUIPlus.jar"), Map.of("plugin.yml", yml("ShopGUIPlus", "1.115.0"),
                "net/brcdev/shopgui/util/NmsVersion.class", "v26_2 v26_3 v26_4"));
        jar(dossier.resolve("packetevents.jar"), Map.of("plugin.yml", yml("packetevents", "2.15.0"),
                "x/ServerVersion.class", "V_26_4"));
        jar(dossier.resolve("ProtocolLib.jar"), Map.of("plugin.yml", yml("ProtocolLib", "5.5.0"),
                "x/MinecraftVersion.class", "26.3 1.26.4 26.40 126.4"));
        List<String> noms = List.of("ShopGUIPlus", "packetevents", "ProtocolLib");
        Versions.Rapport rapport = Versions.analyser(dossier, VersionJeu.depuisJeu("26.4"),
                List.of(), noms, true, 16 * MO, 0L, noms);
        assertEquals(1, rapport.aVerifier().size());
        assertEquals("ProtocolLib", rapport.aVerifier().get(0).nom());
    }

    @Test
    @DisplayName("ignores passe devant a-surveiller")
    void ignoreDevantSurveille(@TempDir Path dossier) throws IOException {
        jar(dossier.resolve("ProtocolLib.jar"), Map.of("plugin.yml", yml("ProtocolLib", "5.5.0")));
        Versions.Rapport rapport = Versions.analyser(dossier, VersionJeu.depuisJeu("26.4"),
                List.of("ProtocolLib"), List.of("ProtocolLib"), true, 16 * MO, 0L, List.of("ProtocolLib"));
        assertTrue(rapport.aVerifier().isEmpty());
    }

    @Test
    @DisplayName("paper-plugin.yml passe avant plugin.yml quand les deux sont dans le jar")
    void paperPluginYmlGagne(@TempDir Path dossier) throws IOException {
        jar(dossier.resolve("Deux.jar"), Map.of(
                "plugin.yml", yml("AncienNom", "0.1"),
                "paper-plugin.yml", yml("VraiNom", "9.9"),
                "a/v26_1/B.class", "x"));
        Versions.Rapport rapport = Versions.analyser(dossier, VersionJeu.depuisJeu("26.4"),
                List.of(), List.of(), true, 16 * MO, 0L, List.of("VraiNom"));
        assertEquals(1, rapport.aVerifier().size());
        assertEquals("VraiNom", rapport.aVerifier().get(0).nom());
        assertEquals("9.9", rapport.aVerifier().get(0).version());
        assertTrue(rapport.eteints().isEmpty());
    }
}
