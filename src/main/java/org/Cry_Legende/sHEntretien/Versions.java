package org.Cry_Legende.sHEntretien;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Lecture des jars du dossier des plugins pour savoir lesquels demandent une mise à jour quand le serveur passe
 * à une nouvelle version de Minecraft.
 *
 * <p>Un plugin qui touche au jeu de près (entités, paquets, monde) range son code propre à chaque version dans
 * un dossier nommé d'après elle ({@code v26_3}, {@code v1_21_R3}), parfois dans un jar à l'intérieur du jar.
 * Ce sont ces noms qu'on lit, sans charger une seule classe : un plugin qui ne livre aucun dossier de ce genre
 * n'a rien à mettre à jour, un plugin qui en livre un pour la version visée est prêt, et un plugin qui en livre
 * mais aucun pour la version visée est <b>à vérifier</b>. Ce n'est pas la même chose que « cassé » : beaucoup de
 * plugins retombent sur un chemin générique et marchent sans module pour la version du jour. La liste sert à
 * savoir où regarder, et elle se refait toute seule à chaque démarrage.
 */
final class Versions {

    /** Nom de fichier d'un jar interne qui est lui-même un module (« nms/v26_3.jar »). */
    private static final Pattern JAR_INTERNE = Pattern.compile("([^/]+)\\.jar$", Pattern.CASE_INSENSITIVE);
    private static final Pattern CLE_YAML = Pattern.compile("^(name|version|api-version):\\s*[\"']?([^\"'\\r\\n#]+)", Pattern.MULTILINE);

    private Versions() {
    }

    /**
     * Un jar lu.
     *
     * @param fichier nom du fichier dans le dossier des plugins
     * @param nom     nom du plugin, ou le nom du fichier quand le jar n'en déclare pas
     * @param version version déclarée par le plugin
     * @param api     {@code api-version} déclarée, pour mémoire (presque aucun plugin ne la monte)
     * @param modules dossiers propres à une version trouvés dans le jar, du plus ancien au plus récent
     * @param actif   vrai quand le serveur a bien activé ce plugin
     * @param surveille vrai quand la configuration demande de parler de ce plugin à chaque fois
     */
    record Jar(String fichier, String nom, String version, String api, List<VersionJeu> modules, boolean actif,
               boolean surveille) {

        /** Vrai quand le plugin n'a rien à mettre à jour pour la version visée. */
        boolean pret(VersionJeu cible) {
            if (this.modules.isEmpty()) {
                return true;
            }
            for (VersionJeu module : this.modules) {
                if (module.memeLigne(cible)) {
                    return true;
                }
            }
            return false;
        }

        /** Le module le plus récent livré, ou null quand le jar n'en livre aucun. */
        VersionJeu dernierModule() {
            return this.modules.isEmpty() ? null : this.modules.get(this.modules.size() - 1);
        }

        /** Les modules livrés, séparés par des virgules. */
        String modulesEnTexte() {
            return String.join(", ", this.modules.stream().map(VersionJeu::toString).toList());
        }
    }

    /**
     * Le bilan d'une lecture.
     *
     * @param cible     version de Minecraft visée
     * @param jars      nombre de jars lus
     * @param aVerifier les plugins qui livrent des modules mais aucun pour la version visée
     * @param eteints   les plugins installés que le serveur n'a pas activés
     * @param millis    durée de la lecture
     * @param arret     pourquoi la lecture s'est arrêtée avant la fin, ou null
     */
    record Rapport(VersionJeu cible, int jars, List<Jar> aVerifier, List<String> eteints, long millis, String arret) {
    }

    /**
     * Lit tous les jars du dossier.
     *
     * @param dossier    le dossier des plugins
     * @param cible      la version de Minecraft visée
     * @param ignores    noms de plugins (ou de fichiers) à laisser de côté, casse ignorée
     * @param surveilles noms de plugins (ou de fichiers) qui écrivent les versions dans leur code et non dans des
     *                   noms de dossiers : dans le bilan tant que leur code ne cite pas la version visée
     * @param imbriques  ouvrir aussi les jars rangés dans un jar
     * @param octetsMax  taille maximale d'un jar interne ouvert, en octets
     * @param millisMax  temps maximal de la lecture ; au-delà, le bilan dit ce qui n'a pas été lu
     * @param actifs     noms des plugins que le serveur a activés
     */
    static Rapport analyser(Path dossier, VersionJeu cible, Collection<String> ignores,
                            Collection<String> surveilles, boolean imbriques,
                            long octetsMax, long millisMax, Collection<String> actifs) {
        long depart = System.nanoTime();
        Set<String> aIgnorer = new LinkedHashSet<>();
        for (String ignore : ignores) {
            aIgnorer.add(ignore.toLowerCase(Locale.ROOT));
        }
        Set<String> aSurveiller = new LinkedHashSet<>();
        for (String surveille : surveilles) {
            aSurveiller.add(surveille.toLowerCase(Locale.ROOT));
        }
        Set<String> enService = new LinkedHashSet<>();
        for (String actif : actifs) {
            enService.add(actif.toLowerCase(Locale.ROOT));
        }
        List<Jar> aVerifier = new ArrayList<>();
        List<String> eteints = new ArrayList<>();
        int lus = 0;
        String arret = null;
        List<Path> fichiers = new ArrayList<>();
        try (DirectoryStream<Path> flux = Files.newDirectoryStream(dossier, "*.jar")) {
            for (Path fichier : flux) {
                fichiers.add(fichier);
            }
        } catch (IOException e) {
            return new Rapport(cible, 0, List.of(), List.of(), 0L, "dossier des plugins illisible : " + e.getMessage());
        }
        fichiers.sort(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)));
        for (Path fichier : fichiers) {
            if (millisMax > 0 && (System.nanoTime() - depart) / 1_000_000L > millisMax) {
                arret = (fichiers.size() - lus) + " jars non lus (plus de " + millisMax + " ms)";
                break;
            }
            Jar jar = lire(fichier, imbriques, octetsMax, enService, aSurveiller);
            lus++;
            if (jar == null || aIgnorer.contains(jar.nom().toLowerCase(Locale.ROOT))
                    || aIgnorer.contains(jar.fichier().toLowerCase(Locale.ROOT))) {
                continue;
            }
            // un plugin sous surveillance n'est prêt que si son jar le prouve : un module pour la version visée, ou
            // son code qui la cite (un plugin ordinaire sans module est prêt d'office, lui non)
            boolean pret = jar.surveille()
                    ? (!jar.modules().isEmpty() && jar.pret(cible)) || citeVersion(fichier, cible)
                    : jar.pret(cible);
            if (!pret) {
                aVerifier.add(jar);
            }
            if (!jar.actif()) {
                eteints.add(jar.nom());
            }
        }
        aVerifier.sort(Comparator.comparing(j -> j.nom().toLowerCase(Locale.ROOT)));
        eteints.sort(Comparator.comparing(n -> n.toLowerCase(Locale.ROOT)));
        return new Rapport(cible, lus, List.copyOf(aVerifier), List.copyOf(eteints),
                (System.nanoTime() - depart) / 1_000_000L, arret);
    }

    /** Lit un jar ; null quand il est illisible. */
    private static Jar lire(Path fichier, boolean imbriques, long octetsMax, Set<String> enService,
                            Set<String> aSurveiller) {
        String nomFichier = fichier.getFileName().toString();
        Set<VersionJeu> modules = new TreeSet<>();
        String nom = null;
        String version = null;
        String api = null;
        try (InputStream brut = Files.newInputStream(fichier); ZipInputStream zip = new ZipInputStream(brut)) {
            ZipEntry entree;
            while ((entree = zip.getNextEntry()) != null) {
                String chemin = entree.getName();
                ajouterModules(chemin, modules);
                if (!entree.isDirectory() && (chemin.equals("plugin.yml") || chemin.equals("paper-plugin.yml"))) {
                    String[] champs = champs(zip.readAllBytes());
                    // paper-plugin.yml passe avant plugin.yml quand les deux sont là : c'est celui que Paper lit
                    if (nom == null || chemin.startsWith("paper-")) {
                        nom = champs[0] == null ? nom : champs[0];
                        version = champs[1] == null ? version : champs[1];
                        api = champs[2] == null ? api : champs[2];
                    }
                } else if (imbriques && !entree.isDirectory() && chemin.toLowerCase(Locale.ROOT).endsWith(".jar")
                        && (entree.getSize() < 0 || entree.getSize() <= octetsMax)) {
                    ajouterModulesInternes(zip.readAllBytes(), octetsMax, modules);
                }
            }
        } catch (IOException | IllegalArgumentException e) {
            return null;
        }
        String nomPlugin = nom == null || nom.isBlank() ? nomFichier : nom.trim();
        return new Jar(nomFichier, nomPlugin,
                version == null ? "?" : version.trim(), api == null ? "" : api.trim(),
                List.copyOf(new ArrayList<>(modules)),
                // un jar sans nom de plugin n'est pas un plugin : rien à dire de son activation
                nom == null || nom.isBlank() || enService.contains(nom.trim().toLowerCase(Locale.ROOT)),
                aSurveiller.contains(nomPlugin.toLowerCase(Locale.ROOT))
                        || aSurveiller.contains(nomFichier.toLowerCase(Locale.ROOT)));
    }

    /**
     * Vrai quand une classe du jar cite la version visée (« v26_4 », « V_26_4 », « 26.4 ») : un plugin qui tient la
     * liste des versions dans son code connaît celles qu'il y écrit. Réservé aux plugins sous surveillance, la
     * lecture des classes d'un jar entier étant bien plus longue que celle de ses noms.
     */
    static boolean citeVersion(Path fichier, VersionJeu cible) {
        Pattern version = Pattern.compile("(?<![0-9.])" + cible.majeure() + "[._]" + cible.mineure() + "(?![0-9])");
        try (InputStream brut = Files.newInputStream(fichier); ZipInputStream zip = new ZipInputStream(brut)) {
            ZipEntry entree;
            while ((entree = zip.getNextEntry()) != null) {
                if (entree.getName().endsWith(".class")
                        && version.matcher(new String(zip.readAllBytes(), StandardCharsets.ISO_8859_1)).find()) {
                    return true;
                }
            }
        } catch (IOException | IllegalArgumentException e) {
            return false; // un jar illisible ne prouve rien
        }
        return false;
    }

    /** Les segments d'un chemin qui sont des noms de module, plus le nom d'un jar interne qui en est un. */
    private static void ajouterModules(String chemin, Set<VersionJeu> modules) {
        for (String segment : chemin.split("/")) {
            VersionJeu module = VersionJeu.depuisModule(segment);
            if (module == null) {
                module = VersionJeu.depuisPasserelle(segment);
            }
            if (module != null) {
                modules.add(module);
            }
        }
        Matcher jar = JAR_INTERNE.matcher(chemin);
        if (jar.find()) {
            VersionJeu module = VersionJeu.depuisModule(jar.group(1));
            if (module != null) {
                modules.add(module);
            }
        }
    }

    /** Lit un jar rangé dans un jar, sans descendre plus loin. */
    private static void ajouterModulesInternes(byte[] octets, long octetsMax, Set<VersionJeu> modules) {
        if (octets.length > octetsMax) {
            return;
        }
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(octets))) {
            ZipEntry entree;
            while ((entree = zip.getNextEntry()) != null) {
                ajouterModules(entree.getName(), modules);
            }
        } catch (IOException | IllegalArgumentException e) {
            // un jar interne illisible ne dit rien de plus que les noms déjà lus
        }
    }

    /** name, version et api-version d'un plugin.yml. */
    private static String[] champs(byte[] octets) {
        String texte = new String(octets, StandardCharsets.UTF_8);
        String[] champs = new String[3];
        Matcher m = CLE_YAML.matcher(texte);
        while (m.find()) {
            int place = switch (m.group(1)) {
                case "name" -> 0;
                case "version" -> 1;
                default -> 2;
            };
            if (champs[place] == null) {
                champs[place] = m.group(2);
            }
        }
        return champs;
    }
}
