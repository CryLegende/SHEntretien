package org.Cry_Legende.sHEntretien.catalogue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Les pages de la documentation du staff : leur texte par section, le rôle de chaque plugin et de chacun de ses fichiers, et le sens de
 * chaque option écrite dans un tableau (« | `limite` | `5` | Nombre de joueurs… | »).
 */
public final class Documentation {

    /** Une page. {@code adresse} : celle du panel, « shhomes » ou « shquetes-objectifs ». {@code plugin} : vrai si elle décrit un plugin. */
    public record Page(String adresse, String titre, String resume, String contenu, boolean plugin) {
        /** L'adresse du plugin dont elle parle : un gros plugin a plusieurs chapitres (« shquetes-objectifs »). */
        String sujet() {
            int tiret = adresse.indexOf('-');
            return tiret > 0 ? adresse.substring(0, tiret) : adresse;
        }
    }

    /** Une section d'une page : ce qui suit un titre. */
    record Section(String titre, String texte) {
    }

    public static final Documentation VIDE = new Documentation(List.of());

    private static final Pattern CASE = Pattern.compile("(?<!\\\\)\\|");
    private static final Pattern CODE = Pattern.compile("`([^`]+)`");
    private static final Pattern TRAIT = Pattern.compile("[|:\\- ]+");
    /** Première colonne d'un tableau qui ne décrit pas des réglages. */
    private static final Set<String> AUTRES = Set.of("commande", "permission", "placeholder", "date", "ligne de console", "geste");
    private static final Set<String> DEFAUTS = Set.of("par defaut", "defaut", "depart");
    private static final Set<String> EXEMPLES = Set.of("type", "exemple");

    final List<Page> pages;
    private final Map<String, Page> parAdresse = new HashMap<>();
    /** Page d'un plugin → ses tableaux d'options, chacun option → sens. */
    private final Map<String, List<Map<String, String>>> tableaux = new HashMap<>();
    /** Page d'un plugin → ce que contient chacun de ses fichiers. */
    private final Map<String, Map<String, String>> fichiers = new HashMap<>();
    private final Map<String, Integer> empreintes = new HashMap<>();

    public Documentation(List<Page> pages) {
        this.pages = List.copyOf(pages);
        for (Page p : pages) {
            parAdresse.put(p.adresse(), p);
            String plugin = p.sujet();
            empreintes.merge(plugin, p.hashCode(), (a, b) -> a * 31 + b);
            relever(p, tableaux.computeIfAbsent(plugin, x -> new ArrayList<>()), fichiers.computeIfAbsent(plugin, x -> new LinkedHashMap<>()));
        }
    }

    private static void relever(Page p, List<Map<String, String>> tableaux, Map<String, String> fichiers) {
        String[] entete = null;
        Map<String, String> tableau = Map.of();
        for (String brute : p.contenu().split("\n")) {
            String ligne = brute.strip();
            if (!ligne.startsWith("|")) {
                entete = null;
                continue;
            }
            String[] cases = CASE.split(ligne.substring(1));
            if (entete == null) {
                entete = cases;
                for (int i = 0; i < cases.length; i++) {
                    entete[i] = Mots.plat(nu(cases[i]));
                }
                tableau = entete[0].equals("fichier") ? fichiers : AUTRES.contains(entete[0]) ? null : new LinkedHashMap<>();
                if (tableau != null && tableau != fichiers) {
                    tableaux.add(tableau);
                }
            } else if (tableau != null && cases.length > 1 && !TRAIT.matcher(ligne).matches()) {
                option(entete, cases, tableau);
            }
        }
        tableaux.removeIf(Map::isEmpty);
    }

    private static void option(String[] entete, String[] cases, Map<String, String> tableau) {
        StringBuilder sens = new StringBuilder();
        String defaut = "";
        for (int i = 1; i < cases.length; i++) {
            String c = nu(cases[i]);
            String colonne = i < entete.length ? entete[i] : "";
            if (DEFAUTS.contains(colonne)) {
                defaut = c;
            } else if (!c.isEmpty() && !EXEMPLES.contains(colonne)) {
                sens.append(sens.isEmpty() ? "" : " ").append(c);
            }
        }
        if (sens.isEmpty()) {
            return;
        }
        String s = Catalogue.court(sens.toString(), 500) + (defaut.isEmpty() || defaut.length() > 60 ? "" : " (par défaut : " + defaut + ")");
        String avant = "";
        Matcher k = CODE.matcher(cases[0]);
        while (k.find()) {
            String o = k.group(1).strip();
            // « `base.hote`, `.port` » : le deuxième est rangé à côté du premier
            if (o.startsWith(".") && avant.indexOf('.') > 0) {
                o = avant.substring(0, avant.lastIndexOf('.')) + o;
            }
            if (!o.isEmpty() && !o.startsWith("/") && !o.startsWith("%") && o.indexOf(' ') < 0) {
                tableau.putIfAbsent(o, s);
                avant = o;
            }
        }
    }

    /** Un texte sans sa mise en forme. */
    static String nu(String t) {
        return t.replaceAll("\\[([^]]*)]\\([^)]*\\)", "$1").replaceAll("[`*]+", "").replace("\\|", "|").replaceAll("\\s+", " ").strip();
    }

    /** L'adresse de la page d'un plugin : son nom en minuscules, sans ponctuation. */
    static String adresse(String plugin) {
        return Mots.plat(plugin).replaceAll("[^a-z0-9]", "");
    }

    /** Change quand ce qui est écrit de ce plugin change. */
    int empreinte(String plugin) {
        return empreintes.getOrDefault(adresse(plugin), 0);
    }

    Page page(String adresse) {
        return parAdresse.get(adresse);
    }

    /** Le rôle d'un plugin en une phrase, vide si aucune page n'en parle. */
    String role(String plugin) {
        Page p = parAdresse.get(adresse(plugin));
        return p == null ? "" : p.resume();
    }

    /** Ce que contient un fichier d'un plugin ({@code menus/shop.yml}), d'après sa ligne ou celle de son dossier ; vide si rien n'en parle. */
    String fichier(String plugin, String relatif) {
        Map<String, String> m = fichiers.getOrDefault(adresse(plugin), Map.of());
        String s = m.get(relatif);
        for (int i = relatif.lastIndexOf('/'); s == null && i > 0; i = relatif.lastIndexOf('/', i - 1)) {
            String dossier = relatif.substring(0, i + 1);
            for (Map.Entry<String, String> e : m.entrySet()) {
                // « quetes/ », « quetes/*.yml », « quetes/<page>/<quete>.yml »
                if (e.getKey().equals(dossier) || e.getKey().startsWith(dossier) && e.getKey().matches(".*[*<{].*")) {
                    s = e.getValue();
                    break;
                }
            }
        }
        return s == null ? "" : s;
    }

    /**
     * Le sens des réglages d'un fichier : chemin → phrase. Une option s'écrit en entier dans son tableau (« menu.titre »), ou seulement par
     * son nom quand elle revient dans chaque section (« quantite ») : c'est alors le tableau qui a le plus de clés de la section qui parle.
     */
    Map<String, String> sens(String plugin, Arbre a) {
        List<Map<String, String>> tous = tableaux.get(adresse(plugin));
        if (tous == null || tous.isEmpty()) {
            return Map.of();
        }
        Set<String> chemins = new HashSet<>();
        chemins(a.racine, chemins);
        Map<String, String> sens = new HashMap<>();
        Map<Map<String, String>, Long> communs = new java.util.IdentityHashMap<>();
        tous.forEach(t -> communs.put(t, t.keySet().stream().filter(chemins::contains).count()));
        tous.stream().filter(t -> communs.get(t) > 0).sorted((x, y) -> Long.compare(communs.get(y), communs.get(x)))
                .forEach(t -> t.forEach((o, s) -> {
                    if (chemins.contains(o)) {
                        sens.putIfAbsent(o, s);
                    }
                }));
        a.racine.enfants.forEach(n -> section(n, tous, sens));
        return sens;
    }

    private static void section(Arbre.Noeud n, List<Map<String, String>> tous, Map<String, String> sens) {
        if (n.valeur != null) {
            return;
        }
        Map<String, String> meilleur = null;
        int plus = 1;
        for (Map<String, String> t : tous) {
            int k = 0;
            for (Arbre.Noeud e : n.enfants) {
                k += t.containsKey(e.cle) ? 1 : 0;
            }
            if (k > plus) {
                plus = k;
                meilleur = t;
            }
        }
        if (meilleur != null && (plus >= 3 || plus * 2 >= n.enfants.size())) {
            for (Arbre.Noeud e : n.enfants) {
                String s = meilleur.get(e.cle);
                if (s != null) {
                    sens.putIfAbsent(e.chemin, s);
                }
            }
        }
        n.enfants.forEach(e -> section(e, tous, sens));
    }

    private static void chemins(Arbre.Noeud n, Set<String> l) {
        for (Arbre.Noeud e : n.enfants) {
            l.add(e.chemin);
            chemins(e, l);
        }
    }

    static List<Section> sections(Page p) {
        List<Section> l = new ArrayList<>();
        String titre = "";
        StringBuilder s = new StringBuilder();
        boolean code = false;
        for (String ligne : p.contenu().split("\n", -1)) {
            code ^= ligne.startsWith("```");
            if (!code && (ligne.startsWith("## ") || ligne.startsWith("### "))) {
                ajouter(l, titre, s);
                titre = nu(ligne.replaceFirst("^#+", ""));
                s.setLength(0);
            } else {
                s.append(ligne).append('\n');
            }
        }
        ajouter(l, titre, s);
        return l;
    }

    private static void ajouter(List<Section> l, String titre, StringBuilder s) {
        String t = s.toString().strip();
        if (t.length() >= 30) {
            l.add(new Section(titre.isEmpty() ? "Présentation" : titre, t));
        }
    }
}
