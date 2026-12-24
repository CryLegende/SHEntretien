package org.Cry_Legende.sHEntretien;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CopieTetesTest {

    private static final String TEXTURE = "a67d813ae7ffe5be951a4f41f2aa619a5e3894e85ea5d4986f84949c63d7672e";

    private static String base64(String texte) {
        return Base64.getEncoder().encodeToString(texte.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void uneTeteSEcritCommeHeadDatabaseLaLit() {
        String b64 = base64("{\"textures\":{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/" + TEXTURE + "\"}}}");
        assertEquals("FOOD_DRINKS;12345;Bol  de \u00ab soupe \u00bb;" + TEXTURE + ";1;Noël|Nourriture",
                CopieTetes.ligne("FOOD_DRINKS", "12345", "Bol; de \u00ab soupe \u00bb", b64, true, List.of("Noël", "Nourriture")));
        assertEquals("BLOCKS;7;Pierre;" + TEXTURE + ";0;", CopieTetes.ligne("BLOCKS", "7", "Pierre", b64, false, null));
    }

    @Test
    void uneTeteSansTextureNEstPasEcrite() {
        assertNull(CopieTetes.ligne("BLOCKS", "7", "Pierre", base64("{}"), false, List.of()));
        assertNull(CopieTetes.ligne("BLOCKS", "7", "Pierre", "pas du base64 !", false, List.of()));
        assertNull(CopieTetes.ligne("BLOCKS", null, "Pierre", "", false, List.of()));
    }

    @Test
    void uneBaseIncompleteNeRemplacePasLaCopie(@TempDir Path dossier) throws IOException {
        Path fichier = dossier.resolve(CopieTetes.FICHIER);
        assertTrue(CopieTetes.garder(fichier, tetes(500)).startsWith("pas refaite"));
        assertFalse(Files.exists(fichier));

        assertEquals("40000 têtes", CopieTetes.garder(fichier, tetes(40_000)));
        assertTrue(CopieTetes.garder(fichier, tetes(20_000)).startsWith("pas refaite"));
        assertEquals(40_000, Files.readAllLines(fichier).size());
        assertEquals("41000 têtes", CopieTetes.garder(fichier, tetes(41_000)));
    }

    private static List<String> tetes(int nombre) {
        List<String> lignes = new ArrayList<>();
        for (int i = 0; i < nombre; i++) {
            lignes.add("BLOCKS;" + i + ";Tête;" + TEXTURE + ";0;");
        }
        return lignes;
    }
}
