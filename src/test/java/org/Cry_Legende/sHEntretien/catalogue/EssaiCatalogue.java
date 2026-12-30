package org.Cry_Legende.sHEntretien.catalogue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Le catalogue essayé hors d'un serveur, sur un vrai dossier {@code plugins/} (lecture seule), avec les réglages du jar.
 * <pre>
 * java -cp … EssaiCatalogue etat     &lt;plugins&gt; &lt;pages .md|-&gt; &lt;commandes.json|-&gt; [voisin=dossier…]
 * java -cp … EssaiCatalogue chercher &lt;plugins&gt; &lt;pages&gt; &lt;commandes&gt; &lt;mots ; autres mots&gt;
 * java -cp … EssaiCatalogue lire     &lt;plugins&gt; &lt;pages&gt; &lt;commandes&gt; &lt;référence&gt;
 * java -cp … EssaiCatalogue mesurer  &lt;plugins&gt; &lt;pages&gt; &lt;commandes&gt; &lt;or.json&gt; &lt;fichiers exclus&gt;
 * java -cp … EssaiCatalogue porte    &lt;plugins&gt; &lt;pages&gt; &lt;commandes&gt; &lt;port&gt; &lt;clé&gt; [voisin=dossier…]
 * java -cp … EssaiCatalogue tout     &lt;plugins&gt; &lt;pages&gt; &lt;commandes&gt; &lt;fichier&gt;     tout ce qui peut en sortir, pour y chercher un secret
 * </pre>
 */
public final class EssaiCatalogue {

    private EssaiCatalogue() {
    }

    public static void main(String[] a) throws Exception {
        System.setOut(new java.io.PrintStream(System.out, true, StandardCharsets.UTF_8));
        long debut = System.nanoTime();
        Runtime m = Runtime.getRuntime();
        System.gc();
        long avant = m.totalMemory() - m.freeMemory();
        Catalogue c = catalogue(a);
        int lus = c.rafraichir();
        System.gc();
        Catalogue.Resume r = c.resume();
        System.err.printf("%d fichiers lus, %d gardés, %d entrées, %d mots, %d pages, %d commandes, compté %d Mo, mesuré %d Mo, %d ms, alloué %d Mo%n", lus, r.fichiers(), r.entrees(), r.mots(), r.pages(),
                r.commandes(), r.octets() >> 20, (m.totalMemory() - m.freeMemory() - avant) >> 20, (System.nanoTime() - debut) / 1_000_000,
                ((com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean()).getCurrentThreadAllocatedBytes() >> 20);
        Catalogue.Public pour = new Catalogue.Public(List.of(), Boolean.getBoolean("joueurs"));
        switch (a[0]) {
            case "etat" -> {
                System.out.println("illisibles : " + r.illisibles());
                List<String[]> reglages = c.references().stream().filter(x -> x[0].contains(".") && x[0].contains("#") && !x[0].startsWith("doc:")).toList();
                List<String[]> notres = reglages.stream().filter(x -> x[0].matches("(?:\\w+:)?(?:SH|sh)\\w+/.*")).toList();
                System.out.printf("avec leur sens : %d %% des réglages, %d %% de ceux de nos plugins%n", 100 * reglages.stream().filter(x -> x[1].contains(" — ")).count() / Math.max(1, reglages.size()),
                        100 * notres.stream().filter(x -> x[1].contains(" — ")).count() / Math.max(1, notres.size()));
                long t = System.nanoTime();
                System.out.println("deuxième regard : " + c.rafraichir() + " fichier(s) relus en " + (System.nanoTime() - t) / 1_000_000 + " ms");
            }
            case "chercher" -> System.out.println(c.chercher(new Catalogue.Demande(List.of(a[4].split("\\s*;\\s*")), 10, Set.of(), "", pour)));
            case "lire" -> System.out.println(c.lire(a[4], pour, 6000));
            case "mesurer" -> mesurer(c, Path.of(a[4]), Files.readAllLines(Path.of(a[5])));
            case "porte" -> {
                new Porte(Integer.parseInt(a[4]), a[5], () -> c, Logger.getLogger("essai"));
                System.out.println("prêt");
                Thread.currentThread().join();
            }
            case "gros" -> {
                Map<String, Integer> parFichier = new HashMap<>();
                Map<String, int[]> parPlugin = new HashMap<>();
                for (String[] x : c.references()) {
                    String f = x[0].split("#")[0];
                    if (!f.startsWith("doc:") && !f.contains("commande:")) {
                        parFichier.merge(f, 1, Integer::sum);
                    }
                }
                parFichier.forEach((f, n) -> {
                    int[] t = parPlugin.computeIfAbsent(f.split("/")[0], k -> new int[2]);
                    t[0] += n;
                    t[1]++;
                });
                parPlugin.entrySet().stream().sorted((x, y) -> y.getValue()[0] - x.getValue()[0]).limit(45).forEach(e -> System.out.print(e.getKey() + " " + e.getValue()[0] + "/" + e.getValue()[1] + " · "));
                System.out.println();
                parFichier.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(45).forEach(e -> System.out.println(e.getValue() + " " + e.getKey()));
            }
            case "fichiers" -> {
                Map<String, Integer> par = new java.util.TreeMap<>();
                c.references().forEach(x -> par.merge(x[0].split("#")[0], 1, Integer::sum));
                par.forEach((f, n) -> System.out.println(n + " " + f));
            }
            case "tout" -> tout(c, Path.of(a[4]));
            default -> System.out.println("mode inconnu");
        }
    }

    @SuppressWarnings("unchecked")
    static Catalogue catalogue(String[] a) throws IOException {
        Map<String, Object> config;
        try (InputStream in = EssaiCatalogue.class.getResourceAsStream("/config.yml")) {
            config = (Map<String, Object>) ((Map<String, Object>) new Yaml().load(in)).get("catalogue");
        }
        Map<String, String> synonymes = new HashMap<>();
        ((Map<String, Object>) config.get("synonymes")).forEach((k, v) -> synonymes.put(k, String.valueOf(v)));
        Tri tri = new Tri((List<String>) config.get("dossiers-exclus"), (List<String>) config.get("fichiers-exclus"), (List<String>) config.get("second-plan"),
                (List<String>) config.get("tus-aux-joueurs"),
                ((Number) config.get("fichier-max-ko")).longValue() * 1024);
        List<Dossier> dossiers = new ArrayList<>(List.of(new Dossier("opale", Path.of(a[1]))));
        for (String x : a) {
            int egal = x.indexOf('=');
            if (egal > 0 && Files.isDirectory(Path.of(x.substring(egal + 1)))) {
                dossiers.add(new Dossier(x.substring(0, egal), Path.of(x.substring(egal + 1))));
            }
        }
        Catalogue c = new Catalogue(new Mots(synonymes), tri, dossiers, Integer.getInteger("repos", 0));
        if (!a[2].equals("-")) {
            c.documentation(new Documentation(pages(Path.of(a[2]))));
        }
        c.nomsDuJeu(System.getProperty("noms", (String) config.get("noms-du-jeu")));
        if (!a[3].equals("-")) {
            c.commandes(commandes(Path.of(a[3])));
        }
        return c;
    }

    /** Les pages telles que le panel les exporte : un en-tête « titre: », « adresse: », « resume: », puis le Markdown. */
    static List<Documentation.Page> pages(Path dossier) throws IOException {
        List<Documentation.Page> l = new ArrayList<>();
        try (DirectoryStream<Path> d = Files.newDirectoryStream(dossier, "*.md")) {
            for (Path p : d) {
                String t = Files.readString(p).replace("\r\n", "\n");
                int fin = t.indexOf("\n---\n", 4);
                Map<String, String> e = new LinkedHashMap<>();
                for (String x : t.substring(0, Math.max(0, fin)).split("\n")) {
                    int deux = x.indexOf(": ");
                    if (deux > 0) {
                        e.put(x.substring(0, deux), x.substring(deux + 2).strip().replaceAll("^\"|\"$", ""));
                    }
                }
                l.add(new Documentation.Page(e.getOrDefault("adresse", p.getFileName().toString().replace(".md", "")), e.getOrDefault("titre", ""), e.getOrDefault("resume", ""),
                        t.substring(fin < 0 ? 0 : fin + 5), e.containsKey("depot")));
            }
        }
        return l;
    }

    /** La liste que SHGuard tient des commandes d'Opale. */
    private static List<Catalogue.Commande> commandes(Path p) throws IOException {
        List<Catalogue.Commande> l = new ArrayList<>();
        for (JsonElement e : JsonParser.parseString(JsonParser.parseString(Files.readString(p)).getAsJsonObject().get("c").getAsString()).getAsJsonArray()) {
            JsonObject o = e.getAsJsonObject();
            String nom = o.get("n").getAsString();
            if (nom.startsWith("/") || nom.contains(":")) {
                continue;
            }
            List<String> alias = new ArrayList<>();
            if (o.has("a")) {
                o.getAsJsonArray("a").forEach(x -> alias.add(x.getAsString()));
            }
            alias.removeIf(x -> x.contains(":"));
            l.add(new Catalogue.Commande(nom, alias, o.has("d") ? o.get("d").getAsString() : "", "", o.has("p") ? o.get("p").getAsString() : "?", o.has("j") && o.get("j").getAsBoolean()));
        }
        return l;
    }

    private static void mesurer(Catalogue c, Path or, List<String> exclus) throws IOException {
        JsonArray l = JsonParser.parseString(Files.readString(or)).getAsJsonArray();
        for (String genre : List.of("titre", "questions")) {
            int[] fichier = new int[21];
            int[] reglage = new int[21];
            long signes = 0;
            long t = System.nanoTime();
            for (JsonElement e : l) {
                JsonObject o = e.getAsJsonObject();
                String q = genre.equals("titre") ? o.get("titre").getAsString() : o.getAsJsonArray("questions").get(0).getAsString();
                String r = c.chercher(new Catalogue.Demande(List.of(q), 10, new LinkedHashSet<>(List.of("reglage")), "", new Catalogue.Public(exclus, false)));
                signes += r.length();
                int bonF = 99;
                int bonR = 99;
                int rang = 0;
                for (String ligne : r.split("\n")) {
                    rang++;
                    if (ligne.startsWith("Aussi dans")) {
                        continue;
                    }
                    String ref = ligne.split(" (?:=|\\(|—) ?")[0];
                    for (JsonElement x : o.getAsJsonArray("refs")) {
                        String att = x.getAsString();
                        String fa = att.split("#")[0];
                        if (!ref.split("#")[0].equals(fa)) {
                            continue;
                        }
                        bonF = Math.min(bonF, rang);
                        String ca = att.contains("#") ? att.substring(att.indexOf('#') + 1) : "";
                        String cr = ref.contains("#") ? ref.substring(ref.indexOf('#') + 1) : "";
                        String[] pa = ca.split("\\.");
                        String[] pr = cr.split("\\.");
                        int k = Math.min(2, Math.min(pa.length, pr.length));
                        if (ca.isEmpty() || List.of(pa).subList(0, k).equals(List.of(pr).subList(0, k))) {
                            bonR = Math.min(bonR, rang);
                        }
                    }
                }
                if (Boolean.getBoolean("montrer") && bonR > 10) {
                    System.out.println("RATÉ " + genre + " « " + q + " » attendu " + o.getAsJsonArray("refs") + (bonF <= 10 ? " (bon fichier au rang " + bonF + ")" : ""));
                    r.lines().limit(4).forEach(x -> System.out.println("    " + Catalogue.court(x, 170)));
                }
                for (int i = 1; i <= 20; i++) {
                    fichier[i] += bonF <= i ? 1 : 0;
                    reglage[i] += bonR <= i ? 1 : 0;
                }
            }
            int n = l.size();
            System.out.printf("%-10s bon fichier 1:%d%% 5:%d%% 10:%d%% ; bon réglage 1:%d%% 5:%d%% 10:%d%% ; %d signes ; %.1f ms%n", genre, 100 * fichier[1] / n, 100 * fichier[5] / n,
                    100 * fichier[10] / n, 100 * reglage[1] / n, 100 * reglage[5] / n, 100 * reglage[10] / n, signes / n, (System.nanoTime() - t) / 1e6 / n);
        }
    }

    /** Lit chaque plugin, chaque page et chaque clé de premier niveau en entier, et garde tout ce qui est rendu, lignes de recherche comprises. */
    private static void tout(Catalogue c, Path sortie) throws IOException {
        Set<String> lus = new java.util.HashSet<>();
        try (var w = Files.newBufferedWriter(sortie)) {
            for (String[] x : c.references()) {
                w.write(x[1] + "\n");
                int diese = x[0].indexOf('#');
                String haut = x[0].startsWith("doc:") || diese < 0 ? x[0] : x[0].substring(0, diese + 1) + x[0].substring(diese + 1).split("\\.")[0];
                if (lus.add(haut)) {
                    w.write("@@ " + haut + "\n" + c.lire(haut, Catalogue.Public.EQUIPE, 2_000_000) + "\n");
                }
                if (diese > 0 && lus.add(x[0].substring(0, diese))) {
                    w.write(c.lire(x[0].substring(0, diese), Catalogue.Public.EQUIPE, 200_000) + "\n");
                }
            }
        }
        System.out.println("écrit : " + Files.size(sortie) / 1024 / 1024 + " Mo, " + lus.size() + " lectures");
    }
}
