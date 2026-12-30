package org.Cry_Legende.sHEntretien.catalogue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Un dossier {@code plugins/} : les plugins qui y ont un jar, et leurs fichiers de réglages. Rien n'est à déclarer : un plugin ajouté compte
 * dès que son jar est là, et un plugin retiré ne compte plus, même s'il laisse ses réglages derrière lui. Un dossier sans aucun jar (une
 * copie des réglages) compte en entier.
 */
public final class Dossier {

    /** Une commande telle que le jar la déclare. */
    record Declaree(String nom, List<String> alias, String description, String permission) {
    }

    /** Un plugin installé, d'après son jar. {@code recharge} : la commande qui relit ses réglages, vide s'il n'en déclare pas. */
    record Jar(Path chemin, long date, long taille, String nom, String version, String description, List<Declaree> commandes, String recharge) {
    }

    /** Un fichier de réglages : son chemin relatif à plugins/ avec des « / », sa date et sa taille. */
    record Fichier(String relatif, Path chemin, long date, long taille) {
        String plugin() {
            return relatif.substring(0, relatif.indexOf('/'));
        }
    }

    private static final Pattern RECHARGE = Pattern.compile("\\breload\\b");
    private static final Pattern EXTENSION = Pattern.compile("(?i).*\\.(ya?ml|json|properties)");
    /** Nom de fichier ou de dossier qui finit par une langue : « messages_fr », « en-US », « de ». */
    private static final Pattern LANGUE = Pattern.compile("((?:.*/)?(?:[^/]*[_.\\-])?)([a-z]{2})(?:[_\\-][A-Za-z]{2,4})?(?:\\.\\w+|/.*)");
    private static final Set<String> LANGUES = Set.of(Locale.getISOLanguages());
    private static final Pattern UUID = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    final String serveur;
    final Path racine;
    /** Jars déjà ouverts, par leur chemin. */
    private final Map<Path, Jar> vus = new HashMap<>();
    /** Les plugins installés, par leur nom en minuscules. */
    private volatile Map<String, Jar> jars = Map.of();

    public Dossier(String serveur, Path racine) {
        this.serveur = serveur;
        this.racine = racine.toAbsolutePath().normalize();
    }

    /** Les plugins installés, par leur nom en minuscules. Un jar déjà lu et inchangé n'est pas rouvert. */
    synchronized Map<String, Jar> relireJars() {
        Map<String, Jar> m = new LinkedHashMap<>();
        try (DirectoryStream<Path> l = Files.newDirectoryStream(racine, "*.jar")) {
            for (Path p : l) {
                Jar j = jar(p);
                if (j != null) {
                    m.put(j.nom().toLowerCase(Locale.ROOT), j);
                }
            }
        } catch (IOException e) {
            return jars;
        }
        vus.values().retainAll(m.values());
        jars = m;
        return m;
    }

    Collection<Jar> installes() {
        return jars.values();
    }

    /** Le plugin de ce nom, ou celui dont ce dossier porte le nom suivi d'un tiret (« Geyser-Velocity » : geyser). */
    Jar installe(String plugin) {
        String n = plugin.toLowerCase(Locale.ROOT);
        Jar j = jars.get(n);
        int tiret = n.indexOf('-');
        return j == null && tiret > 0 ? jars.get(n.substring(0, tiret)) : j;
    }

    private Jar jar(Path p) {
        try {
            long date = Files.getLastModifiedTime(p).toMillis();
            long taille = Files.size(p);
            Jar vu = vus.get(p);
            if (vu != null && vu.date() == date && vu.taille() == taille) {
                return vu;
            }
            try (ZipFile z = new ZipFile(p.toFile())) {
                Jar j = lire(z, p, date, taille);
                if (j != null) {
                    vus.put(p, j);
                }
                return j;
            }
        } catch (IOException | RuntimeException e) {
            // jar en cours de remplacement : il compte au prochain passage
            return vus.get(p);
        }
    }

    private static Jar lire(ZipFile z, Path p, long date, long taille) throws IOException {
        ZipEntry velocity = z.getEntry("velocity-plugin.json");
        ZipEntry paper = z.getEntry("paper-plugin.yml") != null ? z.getEntry("paper-plugin.yml") : z.getEntry("plugin.yml");
        if (paper != null) {
            Object o = new Yaml(new SafeConstructor(new LoaderOptions())).load(Arbre.lecteur(texte(z, paper)));
            if (o instanceof Map<?, ?> m && m.get("name") != null) {
                List<Declaree> commandes = new ArrayList<>();
                String[] recharge = {""};
                if (m.get("commands") instanceof Map<?, ?> c) {
                    c.forEach((nom, d) -> {
                        Map<?, ?> x = d instanceof Map<?, ?> y ? y : Map.of();
                        if (recharge[0].isEmpty() && RECHARGE.matcher(nn(x.get("usage")) + " " + nn(x.get("description"))).find()) {
                            recharge[0] = nom + " reload";
                        }
                        Object a = x.get("aliases");
                        commandes.add(new Declaree(String.valueOf(nom), a instanceof List<?> l ? l.stream().map(String::valueOf).toList()
                                : a == null ? List.of() : List.of(String.valueOf(a)), nn(x.get("description")), nn(x.get("permission"))));
                    });
                }
                String nom = String.valueOf(m.get("name"));
                // une permission « shkoth.admin.reload » et une commande au nom du plugin
                if (recharge[0].isEmpty() && m.get("permissions") instanceof Map<?, ?> droits && droits.keySet().stream().anyMatch(k -> String.valueOf(k).endsWith(".reload"))) {
                    recharge[0] = commandes.stream().map(Declaree::nom).filter(nom::equalsIgnoreCase).findFirst().map(x -> x + " reload").orElse("");
                }
                return new Jar(p, date, taille, nom, nn(m.get("version")), nn(m.get("description")), commandes, recharge[0]);
            }
        }
        if (velocity != null) {
            JsonObject o = JsonParser.parseString(texte(z, velocity)).getAsJsonObject();
            JsonElement id = o.get("id");
            if (id != null) {
                return new Jar(p, date, taille, id.getAsString(), o.has("version") ? o.get("version").getAsString() : "",
                        o.has("description") ? o.get("description").getAsString() : "", List.of(), "");
            }
        }
        return null;
    }

    private static String nn(Object o) {
        return o == null ? "" : String.valueOf(o).strip();
    }

    private static String texte(ZipFile z, ZipEntry e) throws IOException {
        try (InputStream in = z.getInputStream(e)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** Le même fichier tel que le jar du plugin le livre, null s'il n'en livre pas. */
    String dansLeJar(String relatif) {
        int barre = relatif.indexOf('/');
        Jar j = barre < 0 ? null : installe(relatif.substring(0, barre));
        if (j == null) {
            return null;
        }
        try (ZipFile z = new ZipFile(j.chemin().toFile())) {
            ZipEntry e = z.getEntry(relatif.substring(barre + 1));
            return e == null || e.isDirectory() || e.getSize() > 1024 * 1024 ? null : texte(z, e);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** Les fichiers de réglages des plugins installés. */
    List<Fichier> fichiers(Tri tri) throws IOException {
        List<Fichier> l = new ArrayList<>();
        Files.walkFileTree(racine, Set.of(), 9, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes a) {
                if (d.equals(racine)) {
                    return FileVisitResult.CONTINUE;
                }
                String nom = d.getFileName().toString();
                boolean retire = racine.equals(d.getParent()) && !jars.isEmpty() && installe(nom) == null;
                return retire || nom.startsWith(".") || tri.dossierExclu(nom) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path f, BasicFileAttributes a) {
                String relatif = racine.relativize(f).toString().replace('\\', '/');
                if (a.isRegularFile() && a.size() > 0 && a.size() <= tri.octetsMax() && relatif.indexOf('/') > 0 && lisible(relatif, tri)) {
                    l.add(new Fichier(relatif, f, a.lastModifiedTime().toMillis(), a.size()));
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path f, IOException e) {
                return FileVisitResult.CONTINUE;
            }
        });
        uneLangue(l);
        l.sort(java.util.Comparator.comparing(Fichier::relatif));
        return l;
    }

    /** Vrai pour un fichier de réglages : ni données, ni dossier caché ou exclu, ni fichier nommé d'après un joueur. */
    boolean lisible(String relatif, Tri tri) {
        String[] parties = relatif.split("/");
        for (int i = 0; i < parties.length - 1; i++) {
            if (parties[i].startsWith(".") || tri.dossierExclu(parties[i])) {
                return false;
            }
        }
        return EXTENSION.matcher(relatif).matches() && !tri.fichierExclu(relatif) && !UUID.matcher(relatif).find();
    }

    /** Des textes livrés en plusieurs langues comptent une fois : en français, sinon en anglais. */
    private static void uneLangue(List<Fichier> l) {
        Map<String, Map<String, List<Fichier>>> groupes = new HashMap<>();
        for (Fichier f : l) {
            java.util.regex.Matcher m = LANGUE.matcher(f.relatif());
            if (m.matches() && LANGUES.contains(m.group(2))) {
                groupes.computeIfAbsent(m.group(1), x -> new HashMap<>()).computeIfAbsent(m.group(2), x -> new ArrayList<>()).add(f);
            }
        }
        for (Map<String, List<Fichier>> g : groupes.values()) {
            String gardee = g.containsKey("fr") ? "fr" : "en";
            if (g.size() > 1 && g.containsKey("en") && g.containsKey(gardee)) {
                g.forEach((langue, fichiers) -> {
                    if (!langue.equals(gardee)) {
                        l.removeAll(fichiers);
                    }
                });
            }
        }
    }

    /** Vrai si un fichier range des joueurs, pas des réglages : des UUID partout. */
    static boolean donnees(String texte) {
        int n = 0;
        java.util.regex.Matcher m = UUID.matcher(texte);
        while (m.find()) {
            n++;
        }
        return n >= 12 && n > texte.length() / 1500;
    }
}
