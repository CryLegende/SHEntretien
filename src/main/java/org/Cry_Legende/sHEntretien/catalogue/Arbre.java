package org.Cry_Legende.sHEntretien.catalogue;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;

import java.io.Reader;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Un fichier de réglages (YAML, JSON ou .properties) tel qu'il est écrit : chaque clé avec sa ligne, sa valeur et son commentaire. Une
 * liste appartient à la clé qui la porte : aucun chemin n'entre dans une liste.
 */
public final class Arbre {

    /** Une clé du fichier. {@code valeur} : null pour une section. {@code debut} et {@code fin} : lignes du fichier, comptées depuis 0. */
    static final class Noeud {
        final String chemin;
        final String cle;
        /** Telle qu'elle est écrite ; une liste y est mise à plat, sections comprises ({@link #OUVRE}), sans ses secrets. Voir {@link #montree}. */
        final String valeur;
        final int debut;
        final int fin;
        final String commentaire;
        /** Première ligne du commentaire collé au-dessus. */
        final int debutCommentaire;
        /** Où sa valeur est écrite ; null à la racine. */
        private final Plage place;
        final List<Noeud> enfants = new ArrayList<>();
        /** Nombre de valeurs rangées dessous, elle comprise. */
        int feuilles;
        private String montree;

        private Noeud(String chemin, String cle, String valeur, int debut, int fin, String commentaire, int debutCommentaire, Plage place) {
            this.chemin = chemin;
            this.cle = cle;
            this.valeur = valeur;
            this.debut = debut;
            this.fin = fin;
            this.commentaire = commentaire;
            this.debutCommentaire = debutCommentaire;
            this.place = place;
        }

        /** Sa valeur, prête à être montrée : secrets masqués. */
        String montree() {
            String m = montree;
            if (m == null) {
                m = SansSecret.valeur(chemin, nette(valeur));
                montree = m;
            }
            return m;
        }

        /** La même, sans ce que range une clé qui se tait dans une de ses listes. */
        String montree(Predicate<String> tue) {
            return valeur.indexOf(OUVRE) < 0 ? montree() : SansSecret.texte(sansTues(valeur, tue));
        }
    }

    /** Un morceau du fichier, de la ligne {@code l1} à la ligne {@code l2}, colonnes en caractères. {@code cle} : sa clé, dans une liste ; vide : un secret. */
    private record Plage(int l1, int c1, int l2, int c2, String cle) {
    }

    /** Dans une liste mise à plat, entourent la valeur d'une clé : « type: ⟨os⟩, chance: ⟨5⟩ ». */
    private static final char OUVRE = '\u0001';
    private static final char FERME = '\u0002';
    /** Une valeur plus longue est coupée : une image, un très long texte. */
    private static final int VALEUR_MAX = 100_000;
    private static final int PROFONDEUR_MAX = 24;

    final String[] lignes;
    final Noeud racine;
    /** Ce qui est rangé dans les listes et peut devoir se cacher : les secrets, et la valeur de chaque clé. */
    private final List<Plage> plages;
    /** Sens de ses réglages d'après la documentation, posé par le catalogue. */
    Map<String, String> sens = Map.of();

    private Arbre(String[] lignes, Noeud racine, List<Plage> plages) {
        this.lignes = lignes;
        this.racine = racine;
        this.plages = plages;
    }

    /**
     * @throws IllegalArgumentException si le fichier ne se lit pas ; le message donne la ligne, jamais son contenu
     */
    static Arbre lire(String nom, String texte) {
        // une fin de ligne ancienne ou rare compte aussi pour le lecteur de YAML : les numéros de lignes doivent rester les mêmes
        String t = texte.replace("\r\n", "\n").replace('\r', '\n').replace('\u0085', ' ').replace('\u2028', ' ').replace('\u2029', ' ').replace(OUVRE, ' ').replace(FERME, ' ');
        if (!t.isEmpty() && t.charAt(0) == '\uFEFF') {
            t = t.substring(1);
        }
        if (nom.endsWith(".json")) {
            // un JSON peut être décalé par des tabulations, que le YAML refuse
            t = t.replace('\t', ' ');
        }
        String[] lignes = t.split("\n", -1);
        Noeud racine = new Noeud("", "", null, 0, lignes.length - 1, "", 0, null);
        List<Plage> plages = new ArrayList<>();
        if (nom.endsWith(".properties")) {
            proprietes(lignes, racine);
        } else {
            LoaderOptions options = new LoaderOptions();
            options.setMaxAliasesForCollections(200);
            options.setCodePointLimit(8 * 1024 * 1024);
            Node n;
            try {
                n = composer(options, nom, t);
            } catch (org.yaml.snakeyaml.error.MarkedYAMLException e) {
                throw new IllegalArgumentException("ligne " + (e.getProblemMark() == null ? "?" : e.getProblemMark().getLine() + 1));
            } catch (RuntimeException e) {
                throw new IllegalArgumentException(e.getClass().getSimpleName());
            }
            if (n instanceof MappingNode m) {
                section(m, racine, lignes, plages, 0);
            }
        }
        compter(racine);
        return new Arbre(lignes, racine, plages);
    }

    /** Un JSON à qui il manque des virgules en fin de ligne se lit quand même : le plugin qui l'a écrit s'en passe aussi. */
    private static Node composer(LoaderOptions options, String nom, String t) {
        try {
            return new Yaml(new SafeConstructor(options)).compose(lecteur(t));
        } catch (org.yaml.snakeyaml.error.MarkedYAMLException e) {
            if (!nom.endsWith(".json")) {
                throw e;
            }
            return new Yaml(new SafeConstructor(options)).compose(lecteur(t.replaceAll("([}\\]\"\\w])([ \t]*\\n\\s*\")", "$1,$2")));
        }
    }

    /** Donne le texte par morceaux qui ne finissent jamais au milieu d'un emoji : SnakeYAML 2.3, celui du serveur, échoue alors. */
    static Reader lecteur(String t) {
        return new Reader() {
            private int place;

            @Override
            public int read(char[] vers, int depuis, int combien) {
                if (place >= t.length()) {
                    return -1;
                }
                int debut = place;
                place = Math.min(t.length(), debut + combien);
                if (place < t.length() && place - debut > 1 && Character.isHighSurrogate(t.charAt(place - 1))) {
                    place--;
                }
                t.getChars(debut, place, vers, depuis);
                return place - debut;
            }

            @Override
            public void close() {
                // rien à fermer
            }
        };
    }

    private static void section(MappingNode m, Noeud parent, String[] lignes, List<Plage> plages, int profondeur) {
        for (NodeTuple tuple : m.getValue()) {
            if (!(tuple.getKeyNode() instanceof ScalarNode k)) {
                continue;
            }
            Node v = tuple.getValueNode();
            int debut = k.getStartMark().getLine();
            Plage place = place(v, lignes, "");
            int fin = sansVides(lignes, debut, Math.max(debut, place.l2()));
            if (m.getFlowStyle() != DumperOptions.FlowStyle.FLOW && v instanceof ScalarNode && place.l1() == place.l2()) {
                // seule sur sa ligne : ce qui suit la valeur est un commentaire, caché avec elle
                place = new Plage(place.l1(), place.c1(), place.l2(), lignes[place.l2()].length(), "");
            }
            String cle = k.getValue();
            String chemin = parent.chemin.isEmpty() ? cle : parent.chemin + "." + cle;
            int haut = hautCommentaire(lignes, debut);
            String commentaire = commentaire(lignes, haut, debut, v);
            if (v instanceof MappingNode s && !s.getValue().isEmpty() && profondeur < PROFONDEUR_MAX) {
                Noeud n = new Noeud(chemin, cle, null, debut, fin, commentaire, haut, place);
                section(s, n, lignes, plages, profondeur + 1);
                parent.enfants.add(n);
            } else {
                String valeur;
                if (v instanceof ScalarNode x) {
                    valeur = x.getValue().length() > VALEUR_MAX ? x.getValue().substring(0, VALEUR_MAX) : x.getValue();
                } else {
                    StringBuilder s = new StringBuilder();
                    aPlat(v, chemin, s, 0);
                    valeur = s.toString();
                    relever(v, chemin, lignes, plages, 0);
                }
                parent.enfants.add(new Noeud(chemin, cle, valeur, debut, fin, commentaire, haut, place));
            }
        }
    }

    /** Où une valeur est écrite. La marque de fin d'un bloc est au début de ce qui le suit : il s'arrête à la ligne d'avant. */
    private static Plage place(Node v, String[] lignes, String cle) {
        int l1 = Math.min(v.getStartMark().getLine(), lignes.length - 1);
        int c1 = colonne(lignes[l1], v.getStartMark().getColumn());
        int l2 = Math.min(v.getEndMark().getLine(), lignes.length - 1);
        int c2 = colonne(lignes[l2], v.getEndMark().getColumn());
        while (l2 > l1 && lignes[l2].substring(0, c2).isBlank()) {
            l2--;
            c2 = lignes[l2].length();
        }
        return new Plage(l1, c1, l2, l1 == l2 ? Math.max(c1, c2) : c2, cle);
    }

    /** Les marques comptent les emojis pour un, Java pour deux. */
    private static int colonne(String ligne, int colonne) {
        return ligne.offsetByCodePoints(0, Math.min(colonne, ligne.codePointCount(0, ligne.length())));
    }

    /** Une liste sur une ligne ; une section y donne « nom: valeur » à la suite, et un secret n'y entre pas. */
    private static void aPlat(Node v, String chemin, StringBuilder s, int profondeur) {
        if (s.length() > VALEUR_MAX || profondeur > 12) {
            return;
        }
        if (v instanceof ScalarNode x) {
            s.append(SansSecret.secret(chemin, x.getValue()) ? SansSecret.MASQUE : x.getValue());
        } else if (v instanceof SequenceNode l) {
            int crainte = SansSecret.crainte(chemin);
            for (int i = 0; i < l.getValue().size() && s.length() <= VALEUR_MAX; i++) {
                s.append(i == 0 ? "" : " / ");
                if (l.getValue().get(i) instanceof ScalarNode x) {
                    s.append(SansSecret.secret(crainte, x.getValue()) ? SansSecret.MASQUE : x.getValue());
                } else {
                    aPlat(l.getValue().get(i), chemin, s, profondeur + 1);
                }
            }
        } else if (v instanceof MappingNode m) {
            boolean premier = true;
            for (NodeTuple t : m.getValue()) {
                if (t.getKeyNode() instanceof ScalarNode k) {
                    s.append(premier ? "" : ", ").append(k.getValue()).append(": ").append(OUVRE);
                    aPlat(t.getValueNode(), chemin + "." + k.getValue(), s, profondeur + 1);
                    s.append(FERME);
                    premier = false;
                }
            }
        }
    }

    /** Note ce qu'une liste range et qui peut devoir se cacher : ses secrets, et la valeur de chacune de ses clés. */
    private static void relever(Node v, String chemin, String[] lignes, List<Plage> plages, int profondeur) {
        if (profondeur > 12) {
            plages.add(place(v, lignes, ""));
        } else if (v instanceof ScalarNode x) {
            if (SansSecret.secret(chemin, x.getValue())) {
                plages.add(place(v, lignes, ""));
            }
        } else if (v instanceof SequenceNode l) {
            int crainte = SansSecret.crainte(chemin);
            for (Node n : l.getValue()) {
                if (!(n instanceof ScalarNode x)) {
                    relever(n, chemin, lignes, plages, profondeur + 1);
                } else if (SansSecret.secret(crainte, x.getValue())) {
                    plages.add(place(n, lignes, ""));
                }
            }
        } else if (v instanceof MappingNode m) {
            for (NodeTuple t : m.getValue()) {
                if (t.getKeyNode() instanceof ScalarNode k) {
                    plages.add(place(t.getValueNode(), lignes, k.getValue()));
                    relever(t.getValueNode(), chemin + "." + k.getValue(), lignes, plages, profondeur + 1);
                }
            }
        }
    }

    /** Une valeur sans les marques qui y délimitent ses clés. */
    static String nette(String valeur) {
        return valeur.indexOf(OUVRE) < 0 ? valeur : valeur.replace(String.valueOf(OUVRE), "").replace(String.valueOf(FERME), "");
    }

    /** Une liste mise à plat, sans la valeur des clés qui se taisent. */
    private static String sansTues(String valeur, Predicate<String> tue) {
        StringBuilder s = new StringBuilder(valeur.length());
        int cachees = 0;
        for (int i = 0; i < valeur.length(); i++) {
            char c = valeur.charAt(i);
            if (c == OUVRE) {
                if (cachees > 0) {
                    cachees++;
                } else {
                    // « …, chance: » : le nom va de la dernière séparation aux deux-points
                    String avant = s.substring(0, Math.max(0, s.length() - 2));
                    String cle = avant.substring(Math.max(avant.lastIndexOf(", "), avant.lastIndexOf(" / ") + 1) + 1);
                    if (tue.test(cle)) {
                        s.append(Tri.TU);
                        cachees = 1;
                    }
                }
            } else if (c == FERME) {
                cachees = Math.max(0, cachees - 1);
            } else if (cachees == 0) {
                s.append(c);
            }
        }
        return s.toString();
    }

    private static int sansVides(String[] lignes, int debut, int fin) {
        int f = fin;
        while (f > debut && (lignes[f].isBlank() || lignes[f].stripLeading().startsWith("#"))) {
            f--;
        }
        return f;
    }

    /** Première ligne du commentaire collé au-dessus d'une clé, arrêté à un trait ; la ligne de la clé s'il n'y en a pas. */
    private static int hautCommentaire(String[] lignes, int cle) {
        int h = cle;
        while (h > 0 && lignes[h - 1].stripLeading().startsWith("#") && lignes[h - 1].chars().anyMatch(Character::isLetterOrDigit)) {
            h--;
        }
        return h;
    }

    private static String commentaire(String[] lignes, int haut, int cle, Node valeur) {
        StringBuilder s = new StringBuilder();
        for (int i = haut; i < cle; i++) {
            ajouter(s, lignes[i]);
        }
        // à droite de la valeur, ou de la clé d'une section
        String ligne = lignes[cle];
        int depuis = valeur instanceof ScalarNode x && x.getEndMark().getLine() == cle ? colonne(ligne, x.getEndMark().getColumn()) : ligne.indexOf(':') + 1;
        if (depuis > 0 && depuis < ligne.length()) {
            String reste = ligne.substring(depuis).strip();
            if (reste.startsWith("#")) {
                ajouter(s, reste);
            }
        }
        return SansSecret.commentaire(s.toString());
    }

    private static void ajouter(StringBuilder s, String ligne) {
        String t = ligne.strip();
        int i = 0;
        while (i < t.length() && "#-=*─═ ".indexOf(t.charAt(i)) >= 0) {
            i++;
        }
        int f = t.length();
        while (f > i && "#=*─═ ".indexOf(t.charAt(f - 1)) >= 0) {
            f--;
        }
        if (f - i > 2) {
            if (!s.isEmpty()) {
                s.append(' ');
            }
            s.append(t, i, f);
        }
    }

    private static void proprietes(String[] lignes, Noeud racine) {
        for (int i = 0; i < lignes.length; i++) {
            String l = lignes[i].strip();
            int egal = l.indexOf('=');
            if (l.isEmpty() || l.startsWith("#") || l.startsWith("!") || egal <= 0) {
                continue;
            }
            String cle = l.substring(0, egal).strip();
            int haut = hautCommentaire(lignes, i);
            StringBuilder s = new StringBuilder();
            for (int j = haut; j < i; j++) {
                ajouter(s, lignes[j]);
            }
            racine.enfants.add(new Noeud(cle, cle, l.substring(egal + 1).strip(), i, i, SansSecret.commentaire(s.toString()), haut,
                    new Plage(i, lignes[i].indexOf('=') + 1, i, lignes[i].length(), "")));
        }
    }

    private static int compter(Noeud n) {
        n.feuilles = n.valeur != null ? 1 : n.enfants.stream().mapToInt(Arbre::compter).sum();
        return n.feuilles;
    }

    /** La clé d'un chemin (« a.b.c »), ou la plus proche au-dessus ; {@link #racine} si même la première manque. */
    Noeud proche(String chemin) {
        Noeud n = racine;
        String reste = chemin;
        while (!reste.isEmpty()) {
            Noeud suite = null;
            for (Noeud e : n.enfants) {
                // une clé peut contenir un point : la plus longue qui colle
                if ((reste.equals(e.cle) || reste.startsWith(e.cle + ".")) && (suite == null || e.cle.length() > suite.cle.length())) {
                    suite = e;
                }
            }
            if (suite == null) {
                return n;
            }
            n = suite;
            reste = reste.length() > suite.cle.length() ? reste.substring(suite.cle.length() + 1) : "";
        }
        return n;
    }

    /** Chaque valeur du fichier par son chemin, dans l'ordre. */
    Map<String, String> valeurs() {
        Map<String, String> m = new LinkedHashMap<>();
        valeurs(racine, m);
        return m;
    }

    private static void valeurs(Noeud n, Map<String, String> m) {
        for (Noeud e : n.enfants) {
            if (e.valeur != null) {
                m.put(e.chemin, e.valeur);
            } else {
                valeurs(e, m);
            }
        }
    }

    /** Le résumé écrit en tête du fichier, avant sa première clé. */
    String entete(int max) {
        StringBuilder s = new StringBuilder();
        for (String l : lignes) {
            if (!l.isBlank() && !l.startsWith("#") || s.length() > max) {
                break;
            }
            ajouter(s, l);
        }
        return Catalogue.court(SansSecret.commentaire(s.toString()), max);
    }

    /**
     * Les lignes d'une clé telles qu'elles sont écrites, son commentaire compris, secrets masqués.
     *
     * @param tue vrai pour une clé dont ni la valeur ni le commentaire ne se montrent
     */
    String extrait(Noeud n, Predicate<String> tue) {
        String[] vues = lignes.clone();
        List<Cache> caches = new ArrayList<>();
        for (Plage p : plages) {
            if (p.l1() >= n.debut && p.l1() <= n.fin && (p.cle().isEmpty() || tue.test(p.cle()))) {
                caches.add(new Cache(p, p.cle().isEmpty() ? SansSecret.MASQUE : Tri.TU));
            }
        }
        aCacher(n, tue, caches, vues);
        // de la fin vers le début : ce qui est caché à droite ne décale pas ce qui l'est à gauche
        caches.sort(Comparator.comparingInt((Cache c) -> c.p().l1()).thenComparingInt(c -> c.p().c1()).thenComparingInt(c -> -c.p().l2()).thenComparingInt(c -> -c.p().c2()));
        List<Cache> separes = new ArrayList<>();
        for (Cache c : caches) {
            Plage d = separes.isEmpty() ? null : separes.getLast().p();
            if (d == null || c.p().l1() > d.l2() || c.p().l1() == d.l2() && c.p().c1() >= d.c2()) {
                separes.add(c);
            }
        }
        separes.reversed().forEach(c -> cacher(vues, c.p(), c.par()));
        int retrait = n == racine ? 0 : lignes[n.debut].length() - lignes[n.debut].stripLeading().length();
        StringBuilder s = new StringBuilder();
        for (int i = n == racine ? 0 : n.debutCommentaire; i <= n.fin && i < vues.length; i++) {
            if (vues[i] == null) {
                continue;
            }
            String l = vues[i].stripLeading().startsWith("#") ? SansSecret.commentaire(vues[i]) : SansSecret.ligne(vues[i]);
            int blancs = l.length() - l.stripLeading().length();
            s.append(l.substring(Math.min(retrait, blancs)).stripTrailing()).append('\n');
        }
        return s.toString().stripTrailing();
    }

    private record Cache(Plage p, String par) {
    }

    private static void aCacher(Noeud n, Predicate<String> tue, List<Cache> caches, String[] vues) {
        boolean tait = n.place != null && tue.test(n.cle);
        if (tait || n.valeur != null && n.place != null && SansSecret.secret(n.chemin, n.valeur)) {
            caches.add(new Cache(n.place, tait ? Tri.TU : SansSecret.MASQUE));
            for (int i = n.debutCommentaire; tait && i < n.debut; i++) {
                vues[i] = null;
            }
            return;
        }
        n.enfants.forEach(e -> aCacher(e, tue, caches, vues));
    }

    private static void cacher(String[] vues, Plage p, String par) {
        String ligne = vues[p.l1()];
        String derniere = vues[p.l2()];
        if (p.l1() == p.l2()) {
            vues[p.l1()] = ligne.substring(0, p.c1()) + par + ligne.substring(p.c2());
            return;
        }
        vues[p.l1()] = ligne.substring(0, p.c1()) + par;
        for (int i = p.l1() + 1; i < p.l2(); i++) {
            vues[i] = null;
        }
        String reste = derniere.substring(p.c2());
        vues[p.l2()] = reste.isBlank() ? null : reste;
    }
}
