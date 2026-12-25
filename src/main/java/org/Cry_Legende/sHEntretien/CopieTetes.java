package org.Cry_Legende.sHEntretien;

import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Copie locale des têtes de HeadDatabase. Il retélécharge toute sa base à chaque démarrage, chez GitHub puis chez
 * minecraft-heads.com : les deux injoignables, il n'a plus une seule tête et la boutique de têtes reste vide jusqu'au
 * démarrage suivant. Il sait lire {@code local.database} quand GitHub ne répond pas, mais ne l'écrit jamais : c'est fait
 * ici, d'après les têtes qu'il vient de charger. GitHub répond : ce fichier ne sert pas, les têtes nouvelles arrivent
 * comme avant.
 * <p>
 * HeadDatabase n'est lu que par réflexion : absent ou changé, rien n'est écrit et les autres tâches continuent.
 */
final class CopieTetes {

    static final String FICHIER = "local.database";
    /** Rien de moins n'est une base complète : elle compte plusieurs dizaines de milliers de têtes. */
    static final int MINIMUM = 10_000;
    /** Joueurs en ligne, têtes ajoutées par le serveur, têtes cachées : pas dans la base téléchargée. */
    private static final Set<String> A_PART = Set.of("ONLINE_PLAYERS", "CUSTOM", "CUSTOM2", "CUSTOM3", "CUSTOM4", "CUSTOM5", "DISABLED", "SEARCH");
    private static final Pattern TEXTURE = Pattern.compile("/texture/([0-9a-fA-F]{20,})");

    private CopieTetes() {
    }

    /**
     * Écrit la copie dans le dossier de HeadDatabase.
     *
     * @return ce qui a été fait, pour la console et /shentretien statut
     */
    static String ecrire(Plugin headDatabase) throws IOException, ReflectiveOperationException {
        ClassLoader classes = headDatabase.getClass().getClassLoader();
        Class<?> api = classes.loadClass("me.arcaniax.hdb.api.HeadDatabaseAPI");
        Class<?> categories = classes.loadClass("me.arcaniax.hdb.enums.CategoryEnum");
        Object base = api.getConstructor().newInstance();
        Map<String, String> lignes = new LinkedHashMap<>();
        for (Object categorie : categories.getEnumConstants()) {
            String nom = ((Enum<?>) categorie).name();
            if (A_PART.contains(nom)) {
                continue;
            }
            Object tetes = api.getMethod("getHeads", categories).invoke(base, categorie);
            if (tetes == null) {
                continue;
            }
            for (Object tete : new ArrayList<>((Collection<?>) tetes)) {
                Class<?> type = tete.getClass();
                String id = (String) type.getField("id").get(tete);
                String ligne = ligne(nom, id, (String) type.getField("name").get(tete), (String) type.getField("b64").get(tete),
                        type.getField("recent").getBoolean(tete), (Collection<?>) type.getField("tags").get(tete));
                if (ligne != null) {
                    lignes.putIfAbsent(id, ligne);
                }
            }
        }
        return garder(headDatabase.getDataFolder().toPath().resolve(FICHIER), new ArrayList<>(lignes.values()));
    }

    /** Une tête, comme HeadDatabase la télécharge : catégorie;numéro;nom;texture;nouvelle;étiquettes. Null si elle est illisible. */
    static String ligne(String categorie, String id, String nom, String base64, boolean nouvelle, Collection<?> etiquettes) {
        if (id == null || nom == null || base64 == null) {
            return null;
        }
        Matcher texture;
        try {
            texture = TEXTURE.matcher(new String(Base64.getDecoder().decode(base64), StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (!texture.find()) {
            return null;
        }
        List<String> propres = etiquettes == null ? List.of() : etiquettes.stream().map(e -> propre(String.valueOf(e)).replace("|", " ")).toList();
        return propre(categorie) + ';' + propre(id) + ';' + propre(nom) + ';' + texture.group(1) + ';' + (nouvelle ? 1 : 0) + ';' + String.join("|", propres);
    }

    private static String propre(String texte) {
        return texte.replaceAll("[;\"\\r\\n]", " ").trim();
    }

    /** Remplace la copie d'un coup. Une base à moitié chargée ne remplace jamais une copie complète. */
    static String garder(Path fichier, List<String> lignes) throws IOException {
        long avant = 0;
        if (Files.isRegularFile(fichier)) {
            try (var lues = Files.lines(fichier, StandardCharsets.UTF_8)) {
                avant = lues.count();
            }
        }
        if (lignes.size() < MINIMUM || lignes.size() < avant * 0.9) {
            return "pas refaite, HeadDatabase n'a chargé que " + lignes.size() + " têtes (copie en place : " + avant + ")";
        }
        Path neuf = fichier.resolveSibling(fichier.getFileName() + ".part");
        Files.write(neuf, lignes, StandardCharsets.UTF_8);
        Files.move(neuf, fichier, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        return lignes.size() + " têtes";
    }
}
