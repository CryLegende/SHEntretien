package org.Cry_Legende.sHEntretien.catalogue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tout ce que le serveur sait de lui-même, cherchable en quelques millisecondes : chaque réglage de chaque plugin installé avec sa valeur
 * et son sens, la documentation du staff et les commandes. Il se tient seul : un plugin ajouté y entre, un plugin retiré en sort, un fichier
 * changé est relu, et rien n'est à déclarer. Rien ici ne dépend du serveur de jeu, tout se lit hors de ses fils, et aucun secret n'en sort
 * ({@link SansSecret}).
 * <p>
 * Une référence s'écrit {@code Plugin/fichier.yml#chemin.du.reglage}, {@code doc:page#Titre} ou {@code commande:/nom} ; celle d'un autre
 * serveur que le premier commence par son nom ({@code lobby:SHTab/config.yml#…}).
 */
public final class Catalogue {

    /** Une commande de ce serveur. {@code joueurs} : null quand on ne sait pas si un joueur ordinaire y a droit. */
    public record Commande(String nom, List<String> alias, String description, String permission, String plugin, Boolean joueurs) {
    }

    /**
     * Ce qu'on cherche.
     *
     * @param demandes plusieurs façons de dire la même chose
     * @param nombre   réponses au plus pour chacune
     * @param genres   reglage, doc, commande ; vide : tout
     * @param serveur  nom d'un serveur, « tous », ou vide pour le premier
     */
    public record Demande(List<String> demandes, int nombre, Set<String> genres, String serveur, Public pour) {
    }

    /**
     * Pour qui est la réponse.
     *
     * @param exclus  motifs de fichiers à taire, relatifs à plugins/
     * @param joueurs vrai si elle peut être redite à un joueur : ni contenu secret, ni chances, ni commande réservée
     */
    public record Public(List<String> exclus, boolean joueurs) {
        public static final Public EQUIPE = new Public(List.of(), false);
    }

    /** Une réponse : sa référence, ce qui y est écrit et ce que ça veut dire. */
    public record Reponse(String reference, String valeur, String sens) {
        /** Sur une ligne, pour une IA. */
        String ligne() {
            return reference + valeur + (sens.isEmpty() ? "" : " — " + sens);
        }
    }

    /** Ce qu'une recherche a trouvé, puis les autres fichiers où ces mots reviennent. */
    public record Trouvailles(List<Reponse> reponses, List<String> aussi) {
    }

    private record Etat(List<Segment> segments, int[] frequences, int entrees, Map<String, String> illisibles, long le, long duree) {
    }

    /** Une réponse : l'entrée {@code i} de ce segment. */
    private record Trouve(Segment s, int i, float note) {
    }

    private record Garde(long date, long taille, int documentation, Arbre arbre) {
    }

    /** {@code raison} : vide pour un fichier de données, sinon ce qui empêche de le lire. */
    private record Ecarte(long date, long taille, String raison, long lu) {
    }

    private static final Pattern RECHARGE = Pattern.compile("/((?:[\\w-]+:)?[\\w-]+)((?: [\\w-]+)?) (reload|recharger)\\b");
    private static final Pattern NOM = Pattern.compile("(?i)(?:name|nom|title|titre|display[-_]?name|menu[-_]?title|description|lore|texte?|message)");
    /** « OAK_DOOR », « ENDERMAN », « oak_door » : ce qui peut être un objet du jeu dans une valeur. */
    private static final Pattern IDENTIFIANT = Pattern.compile("\\b(?:[A-Z][A-Z0-9_]{2,}|[a-z][a-z0-9]*_[a-z0-9_]+)\\b");
    /** Une section de plus de valeurs que ça se montre par ses sous-sections : prise en bloc, on y lirait la valeur du voisin. */
    private static final int BLOC = 10;
    /** Caractères d'une valeur comptés dans l'entrée d'une section qui la contient. */
    private static final int VALEUR_COURTE = 420;
    /** Un fichier que son plugin réécrit sans arrêt n'est indexé de nouveau qu'après ce temps ; ce qu'on en lit est toujours du moment. */
    private static final long REPOS = 600_000;
    /** Nombre de changements de suite, chacun moins de {@link #REPOS} après le précédent, qui font d'un fichier un fichier de données. */
    private static final int VIVANT = 3;
    private static final String OUVERTE = ", ouverte aux joueurs";
    private static final String PAS_AUX_JOUEURS = "Ceci ne se dit pas aux joueurs.";
    private static final Predicate<String> RIEN_A_TAIRE = x -> false;
    private static final String RETIRE = "(Plugin absent des serveurs.)";
    private static final int ENTREES_MAX = 6_000;
    private static final int ENFANTS_MAX = 600;

    /** « shworldeditjoueur » → « SHWorldEditJoueur », pour qui tape un nom de plugin en minuscules. */
    private volatile Map<String, String> nomsDePlugins = Map.of();
    private final Mots mots;
    private final Tri tri;
    private final List<Dossier> dossiers;
    private final Segment.Dictionnaire dictionnaire = new Segment.Dictionnaire();
    private final Map<String, Garde> arbres = Collections.synchronizedMap(new LinkedHashMap<>(64, .75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Garde> e) {
            return size() > 48;
        }
    });
    private volatile Documentation documentation = Documentation.VIDE;
    private volatile List<Commande> commandes = List.of();
    /** Fichier des noms français du jeu, cherché dans le dossier de chaque plugin ; vide : sans eux. */
    private volatile String fichierDesNoms = "";
    /** « water_bucket » → « Seau d'eau », lus dans ce fichier. */
    private volatile Map<String, String> noms = Map.of();
    private String nomsLus = "";
    /** Repos entre deux fichiers de la première lecture, pour l'étaler, en millisecondes. */
    private final int repos;
    /** Fichiers lus puis laissés de côté (données de joueurs, YAML illisible), pour ne pas les relire à chaque fois. */
    private final Map<String, Ecarte> ecartes = new HashMap<>();
    private String commandesIndexees = "";
    private List<Segment> lesCommandes = List.of();
    private volatile Etat etat = new Etat(List.of(), new int[0], 0, Map.of(), 0, 0);

    /**
     * @param dossiers le premier est celui du serveur lui-même, dont le nom ne s'écrit pas devant ses références
     * @param repos    millisecondes laissées au serveur entre deux fichiers de la première lecture
     */
    public Catalogue(Mots mots, Tri tri, List<Dossier> dossiers, int repos) {
        this.mots = mots;
        this.tri = tri;
        this.dossiers = List.copyOf(dossiers);
        this.repos = repos;
    }

    /** Le sens des options et le rôle des plugins en viennent : les réglages de ceux dont la page a changé sont indexés de nouveau. */
    public void documentation(Documentation d) {
        this.documentation = d;
    }

    public void commandes(List<Commande> l) {
        this.commandes = List.copyOf(l);
    }

    /** Un fichier qui donne le nom français de chaque objet du jeu ({@code objets.water_bucket: Seau d'eau}), cherché dans chaque plugin. */
    public void nomsDuJeu(String fichier) {
        this.fichierDesNoms = fichier.strip();
    }

    // ------------------------------------------------------------------ construction

    /**
     * Relit ce qui a changé depuis la dernière fois : plugins ajoutés ou retirés, fichiers, documentation, commandes. À appeler hors des
     * fils du jeu.
     *
     * @return nombre de fichiers indexés
     */
    public synchronized int rafraichir() {
        long debut = System.nanoTime();
        long maintenant = System.currentTimeMillis();
        Etat avant = etat;
        Documentation doc = documentation;
        dossiers.forEach(Dossier::relireJars);
        lireNoms();
        Map<String, String> plugins = new HashMap<>();
        dossiers.forEach(d -> d.installes().forEach(j -> plugins.put(j.nom().toLowerCase(Locale.ROOT), j.nom())));
        nomsDePlugins = plugins;
        Map<String, Segment> anciens = new HashMap<>();
        avant.segments.forEach(s -> anciens.put(cle(s.genre, s.serveur, s.nom), s));
        List<Segment> segments = new ArrayList<>(avant.segments.size() + 64);
        Set<String> presents = new HashSet<>();
        int lus = 0;
        for (Dossier d : dossiers) {
            List<Dossier.Fichier> fichiers;
            try {
                fichiers = d.fichiers(tri);
            } catch (IOException e) {
                // dossier injoignable un instant : ce qu'on en savait reste
                avant.segments.stream().filter(s -> s.genre == Segment.Genre.REGLAGE && s.serveur.equals(d.serveur)).forEach(segments::add);
                continue;
            }
            for (Dossier.Fichier f : fichiers) {
                Dossier.Jar jar = d.installe(f.plugin());
                long contexte = java.util.Objects.hash(jar == null ? 0L : jar.date(), doc.empreinte(f.plugin()), nomsLus);
                String cle = cle(Segment.Genre.REGLAGE, d.serveur, f.relatif());
                presents.add(cle);
                Segment ancien = anciens.get(cle);
                boolean pareil = ancien != null && ancien.contexte == contexte;
                boolean recent = ancien != null && maintenant - ancien.lu < REPOS;
                if (pareil && (ancien.date == f.date() && ancien.taille == f.taille() || recent && ancien.relus >= VIVANT)) {
                    segments.add(ancien);
                    continue;
                }
                Ecarte deja = ecartes.get(cle);
                if (deja != null && (deja.date() == f.date() && deja.taille() == f.taille() || deja.raison().isEmpty() && maintenant - deja.lu() < REPOS)) {
                    continue;
                }
                String raison = "";
                try {
                    String texte = lireTexte(f.chemin());
                    if (pareil && texte.hashCode() == ancien.empreinte) {
                        // réécrit à l'identique par son plugin
                        ancien.date = f.date();
                        ancien.taille = f.taille();
                        segments.add(ancien);
                        continue;
                    }
                    lus++;
                    int relus = pareil && recent ? ancien.relus + 1 : 0;
                    Segment s = indexer(d, f, texte, jar, relus >= VIVANT);
                    if (s != null) {
                        s.date = f.date();
                        s.taille = f.taille();
                        s.empreinte = texte.hashCode();
                        s.contexte = contexte;
                        s.lu = maintenant;
                        s.relus = relus;
                        segments.add(s);
                        ecartes.remove(cle);
                        souffler(avant);
                        continue;
                    }
                } catch (IllegalArgumentException | IOException e) {
                    raison = String.valueOf(e.getMessage());
                } catch (RuntimeException | StackOverflowError e) {
                    // un fichier que personne n'a prévu : il est dit dans /shentretien statut, les autres comptent
                    raison = e.getClass().getSimpleName();
                }
                ecartes.put(cle, new Ecarte(f.date(), f.taille(), raison, maintenant));
            }
        }
        ecartes.keySet().retainAll(presents);
        lus += pages(doc, anciens, segments);
        List<Commande> toutes = commandes;
        String empreinte = toutes.hashCode() + " " + doc.hashCode() + " " + dossiers.stream().map(d -> List.copyOf(d.installes()).hashCode()).toList();
        if (!empreinte.equals(commandesIndexees)) {
            lesCommandes = lesCommandes(doc);
            commandesIndexees = empreinte;
            lus++;
        }
        segments.addAll(lesCommandes);
        if (lus == 0 && avant.le > 0 && segments.size() == avant.segments.size()) {
            return 0;
        }
        int[] frequences = new int[dictionnaire.taille()];
        int entrees = 0;
        for (Segment s : segments) {
            s.compter(frequences);
            entrees += s.entrees.length;
        }
        Map<String, String> illisibles = new TreeMap<>();
        ecartes.forEach((cle, e) -> {
            if (!e.raison().isEmpty()) {
                String[] c = cle.split("\\|", 3);
                illisibles.put(prefixe(c[1]) + c[2], e.raison());
            }
        });
        etat = new Etat(List.copyOf(segments), frequences, entrees, Collections.unmodifiableMap(illisibles), maintenant, (System.nanoTime() - debut) / 1_000_000);
        return lus;
    }

    private static String cle(Segment.Genre genre, String serveur, String nom) {
        return genre + "|" + serveur + "|" + nom;
    }

    /** Pendant la toute première lecture, laisse le processeur et la mémoire au jeu entre deux fichiers. */
    private void souffler(Etat avant) {
        if (avant.le == 0 && repos > 0) {
            java.util.concurrent.locks.LockSupport.parkNanos(repos * 1_000_000L);
        }
    }

    /** Relit les noms du jeu si leur fichier a changé. Plusieurs plugins peuvent en tenir un : le plus récent sert. */
    private void lireNoms() {
        String fichier = fichierDesNoms;
        Path p = null;
        long date = 0;
        if (!fichier.isEmpty()) {
            Dossier d = dossiers.getFirst();
            List<Path> possibles = new ArrayList<>(List.of(d.racine.resolve(fichier)));
            d.installes().forEach(j -> possibles.add(d.racine.resolve(j.nom()).resolve(fichier)));
            for (Path x : possibles) {
                try {
                    if (Files.isRegularFile(x) && Files.getLastModifiedTime(x).toMillis() > date) {
                        p = x;
                        date = Files.getLastModifiedTime(x).toMillis();
                    }
                } catch (IOException e) {
                    // fichier qui vient de disparaître : un autre servira
                }
            }
        }
        String vu = p == null ? "" : p + " " + date;
        if (vu.equals(nomsLus)) {
            return;
        }
        Map<String, String> m = new HashMap<>();
        try {
            if (p != null) {
                for (Arbre.Noeud table : Arbre.lire(fichier, Files.readString(p)).racine.enfants) {
                    for (Arbre.Noeud n : table.enfants) {
                        if (n.valeur != null && n.cle.indexOf('.') < 0) {
                            m.putIfAbsent(n.cle, n.valeur);
                        }
                    }
                }
            }
        } catch (IOException | IllegalArgumentException e) {
            return;
        }
        nomsLus = vu;
        noms = m;
    }

    /** @param vivant vrai si son plugin en change le contenu sans arrêt : des données plus que des réglages, montrées après les autres */
    private Segment indexer(Dossier d, Dossier.Fichier f, String texte, Dossier.Jar jar, boolean vivant) {
        if (Dossier.donnees(texte)) {
            return null;
        }
        Arbre a = Arbre.lire(f.relatif(), texte);
        if (a.racine.enfants.isEmpty()) {
            return null;
        }
        Segment.Construction c = new Segment.Construction(Segment.Genre.REGLAGE, d.serveur, f.relatif(), vivant || tri.secondPlan(f.relatif()), mots, dictionnaire);
        String plugin = f.plugin();
        String endroit = plugin + " " + f.relatif().substring(plugin.length() + 1).replaceFirst("\\.\\w+$", "");
        Map<String, String> sens = sens(plugin, f.relatif(), a);
        String quoi = role(plugin, jar) + " " + documentation.fichier(plugin, f.relatif().substring(plugin.length() + 1)) + " " + a.entete(700);
        for (Arbre.Noeud n : a.racine.enfants) {
            if (n.valeur != null) {
                entree(c, n, "", endroit, quoi, sens);
            } else {
                String haut = n.commentaire;
                for (Arbre.Noeud e : n.enfants) {
                    decouper(c, e, haut, endroit, quoi, sens);
                }
            }
        }
        return c.nombre() == 0 ? null : c.segment();
    }

    /** Une entrée pour cette clé, et une de plus pour chaque sous-section quand elle en range beaucoup. */
    private void decouper(Segment.Construction c, Arbre.Noeud n, String parents, String endroit, String quoi, Map<String, String> sens) {
        if (c.nombre() >= ENTREES_MAX) {
            return;
        }
        entree(c, n, parents, endroit, quoi, sens);
        if (n.feuilles > BLOC && n.enfants.size() <= ENFANTS_MAX) {
            String suite = court((n.commentaire + " " + parents).strip(), 320);
            for (Arbre.Noeud e : n.enfants) {
                decouper(c, e, suite, endroit, quoi, sens);
            }
        }
    }

    private void entree(Segment.Construction c, Arbre.Noeud n, String parents, String endroit, String quoi, Map<String, String> sens) {
        StringBuilder noms = new StringBuilder(nomDuJeu(n)).append(' ');
        StringBuilder corps = new StringBuilder();
        ramasser(n, n.chemin.length(), noms, corps, sens, RIEN_A_TAIRE);
        if (n.valeur != null && n.montree().length() > VALEUR_COURTE) {
            // une longue liste : chacun de ses éléments se cherche
            corps.append(n.montree(), VALEUR_COURTE, n.montree().length()).append(' ');
            nomsDuJeu(n.montree(), corps);
        }
        c.champ(endroit + " " + n.chemin, 3f, 7f, .3f, 40)
                .champ(noms.toString(), 2.5f, 9f, .5f, 60)
                .champ(n.commentaire + " " + sens.getOrDefault(n.chemin, ""), 2f, 14f, .6f, 80)
                .champ(parents, .8f, 20f, .6f, 60)
                .champ(corps.toString(), 1f, 26f, .75f, n.valeur == null ? 220 : 4_000)
                .champ(quoi, .5f, 60f, .3f, 120)
                .finir(n.chemin, null);
    }

    /** Les textes d'une clé et de ce qu'elle range : ce que le joueur en voit d'un côté, tout le reste de l'autre. */
    private void ramasser(Arbre.Noeud n, int depuis, StringBuilder noms, StringBuilder corps, Map<String, String> sens, Predicate<String> tue) {
        if (corps.length() > 6_000) {
            return;
        }
        if (n.valeur == null) {
            for (Arbre.Noeud e : n.enfants) {
                if (!tue.test(e.cle)) {
                    corps.append(nomDuJeu(e)).append(' ');
                    ramasser(e, depuis, noms, corps, sens, tue);
                }
            }
            return;
        }
        String v = tue == RIEN_A_TAIRE ? n.montree() : n.montree(tue);
        if (NOM.matcher(n.cle).matches() && noms.length() < 900) {
            noms.append(court(v, 320)).append(' ');
        }
        corps.append(n.chemin, depuis, n.chemin.length()).append(' ').append(court(v, VALEUR_COURTE)).append(' ');
        nomsDuJeu(v, corps);
        if (n.chemin.length() > depuis) {
            corps.append(court(n.commentaire, 220)).append(' ').append(sens.getOrDefault(n.chemin, "")).append(' ');
        }
    }

    /** Le nom français d'une clé qui désigne un objet du jeu : « OAK_DOOR: 5 », « water_bucket: … », « sand: » devant une section. */
    private String nomDuJeu(Arbre.Noeud n) {
        boolean sur = n.valeur == null || n.cle.indexOf('_') > 0 || !n.cle.isEmpty() && Character.isUpperCase(n.cle.charAt(0)) && n.cle.equals(n.cle.toUpperCase(Locale.ROOT));
        return sur ? noms.getOrDefault(n.cle.toLowerCase(Locale.ROOT), "") : "";
    }

    /** Ajoute les noms français des objets du jeu écrits dans une valeur. */
    private void nomsDuJeu(String valeur, StringBuilder corps) {
        if (noms.isEmpty()) {
            return;
        }
        Matcher m = IDENTIFIANT.matcher(valeur);
        for (int i = 0; i < 40 && m.find(); i++) {
            String nom = noms.get(m.group().toLowerCase(Locale.ROOT));
            if (nom != null) {
                corps.append(nom).append(' ');
            }
        }
    }

    /** Les pages de la documentation, seulement celles qui ont changé ; celle d'un plugin retiré de tous les serveurs passe au second plan. */
    private int pages(Documentation doc, Map<String, Segment> anciens, List<Segment> segments) {
        String serveur = dossiers.getFirst().serveur;
        Set<String> installes = new HashSet<>();
        dossiers.forEach(d -> d.installes().forEach(j -> installes.add(Documentation.adresse(j.nom()))));
        int faites = 0;
        for (Documentation.Page p : doc.pages) {
            boolean retire = p.plugin() && !installes.isEmpty() && !installes.contains(p.sujet());
            long contexte = java.util.Objects.hash(p, retire);
            Segment ancien = anciens.get(cle(Segment.Genre.DOC, serveur, p.adresse()));
            if (ancien != null && ancien.contexte == contexte) {
                segments.add(ancien);
                continue;
            }
            Segment.Construction c = new Segment.Construction(Segment.Genre.DOC, serveur, p.adresse(), retire || tri.secondPlan("doc/" + p.adresse()), mots, dictionnaire);
            Set<String> pris = new HashSet<>();
            for (Documentation.Section s : Documentation.sections(p)) {
                String titre = s.titre();
                for (int n = 2; !pris.add(titre); n++) {
                    titre = s.titre() + " (" + n + ")";
                }
                String texte = (retire ? RETIRE + " " : "") + SansSecret.texte(s.texte());
                c.champ(p.titre() + " " + p.adresse() + " " + titre, 3f, 7f, .3f, 40).champ(titre, 2f, 14f, .6f, 40)
                        .champ(Documentation.nu(texte), 1f, 26f, .75f, 700).champ(p.resume(), .5f, 60f, .3f, 60).finir(titre, texte);
            }
            if (c.nombre() > 0) {
                Segment s = c.segment();
                s.contexte = contexte;
                segments.add(s);
                faites++;
            }
        }
        return faites;
    }

    private List<Segment> lesCommandes(Documentation doc) {
        List<Segment> l = new ArrayList<>();
        for (int i = 0; i < dossiers.size(); i++) {
            Dossier d = dossiers.get(i);
            List<Commande> liste = i == 0 && !commandes.isEmpty() ? commandes : d.installes().stream().flatMap(j -> j.commandes().stream()
                    .map(x -> new Commande(x.nom(), x.alias(), x.description(), x.permission(), j.nom(), null))).toList();
            Segment.Construction c = new Segment.Construction(Segment.Genre.COMMANDE, d.serveur, "commandes", false, mots, dictionnaire);
            for (Commande x : liste) {
                String texte = "/" + x.nom() + (x.alias().isEmpty() ? "" : " (" + String.join(", ", x.alias().stream().map(a -> "/" + a).toList()) + ")")
                        + (x.description().isBlank() ? "" : " : " + Mots.visible(x.description()))
                        + " [" + x.plugin() + (x.joueurs() == null ? "" : x.joueurs() ? OUVERTE : ", réservée")
                        + (x.permission().isBlank() ? "" : ", permission " + x.permission()) + "]";
                c.champ(x.nom() + " " + String.join(" ", x.alias()), 4f, 4f, .3f, 30).champ(x.description(), 2.5f, 10f, .5f, 60)
                        .champ(x.plugin() + " " + doc.role(x.plugin()), .6f, 30f, .4f, 50).finir("/" + x.nom(), texte);
            }
            if (c.nombre() > 0) {
                l.add(c.segment());
            }
        }
        return l;
    }

    // ------------------------------------------------------------------ recherche

    /** Les endroits trouvés, du plus proche au plus lointain, ceux de chaque façon de demander à tour de rôle. */
    public Trouvailles trouver(Demande q) {
        Etat e = etat;
        List<Segment> choisis = choisir(e, q);
        List<List<Trouve>> listes = new ArrayList<>();
        Map<String, Integer> autres = new LinkedHashMap<>();
        for (String d : q.demandes().subList(0, Math.min(6, q.demandes().size()))) {
            listes.add(chercher(e, choisis, d, Math.clamp(q.nombre(), 1, 20), q.pour().joueurs(), autres));
        }
        Map<String, Reponse> vus = new LinkedHashMap<>();
        int max = listes.stream().mapToInt(List::size).max().orElse(0);
        for (int rang = 0; rang < max; rang++) {
            for (List<Trouve> l : listes) {
                if (rang < l.size()) {
                    Trouve t = l.get(rang);
                    vus.computeIfAbsent(reference(t), x -> reponse(t, q.pour().joueurs()));
                }
            }
        }
        Set<String> montres = new HashSet<>();
        vus.keySet().forEach(r -> montres.add(r.indexOf('#') < 0 ? r : r.substring(0, r.indexOf('#'))));
        List<String> suite = autres.entrySet().stream().filter(x -> !montres.contains(x.getKey())).sorted((a, b) -> b.getValue() - a.getValue()).limit(8)
                .map(x -> x.getKey() + (x.getValue() > 1 ? " (" + x.getValue() + ")" : "")).toList();
        return new Trouvailles(List.copyOf(vus.values()), suite);
    }

    /** La même chose en texte : un endroit par ligne, la référence, la valeur, puis le sens. */
    public String chercher(Demande q) {
        Trouvailles t = trouver(q);
        if (t.reponses().isEmpty()) {
            return "Rien trouvé. Essayez le nom anglais du réglage, le mot que le joueur lit en jeu, ou le nom du plugin.";
        }
        StringBuilder s = new StringBuilder();
        t.reponses().forEach(x -> s.append(x.ligne()).append('\n'));
        if (!t.aussi().isEmpty()) {
            s.append("Aussi dans : ").append(String.join(", ", t.aussi())).append('\n');
        }
        return s.toString();
    }

    private List<Segment> choisir(Etat e, Demande q) {
        String serveur = q.serveur() == null || q.serveur().isBlank() ? dossiers.getFirst().serveur : q.serveur().strip().toLowerCase(Locale.ROOT);
        List<Pattern> exclus = Tri.motifs(q.pour().exclus());
        return e.segments.stream().filter(s -> (serveur.equals("tous") || s.serveur.equals(serveur) || s.genre == Segment.Genre.DOC)
                && (q.genres().isEmpty() || q.genres().contains(s.genre.name().toLowerCase(Locale.ROOT)))
                && (s.genre != Segment.Genre.DOC || !q.pour().joueurs())
                && (s.genre != Segment.Genre.REGLAGE || (exclus.isEmpty() || !Tri.un(exclus, s.nom)) && (!q.pour().joueurs() || !tri.tu(s.nom)))).toList();
    }

    private List<Trouve> chercher(Etat e, List<Segment> segments, String demande, int nombre, boolean joueurs, Map<String, Integer> autres) {
        List<Integer> cherches = new ArrayList<>();
        StringBuilder dite = new StringBuilder();
        for (String m : demande.split("\\s+")) {
            dite.append(nomsDePlugins.getOrDefault(m.toLowerCase(Locale.ROOT), m)).append(' ');
        }
        for (String m : new LinkedHashSet<>(mots.de(dite.toString()))) {
            int n = connu(m, e);
            if (n >= 0 && !cherches.contains(n)) {
                cherches.add(n);
            }
            if (cherches.size() >= 12) {
                break;
            }
        }
        if (cherches.isEmpty()) {
            return List.of();
        }
        List<Trouve> tous = new ArrayList<>();
        for (Segment s : segments) {
            float[] notes = null;
            byte[] vus = null;
            for (int m : cherches) {
                if (notes == null) {
                    notes = new float[s.entrees.length];
                    vus = new byte[s.entrees.length];
                }
                int df = m < e.frequences.length ? e.frequences[m] : 0;
                s.noter(m, (float) Math.log(1 + (e.entrees - df + .5) / (df + .5)), notes, vus);
            }
            for (int i = 0; i < notes.length; i++) {
                if (vus[i] > 0 && (!joueurs || !tue(s, i))) {
                    tous.add(new Trouve(s, i, notes[i] * (.3f + .7f * vus[i] / cherches.size()) * (s.secondPlan ? .35f : 1f)));
                }
            }
        }
        tous.sort((a, b) -> Float.compare(b.note(), a.note()));
        List<Trouve> l = new ArrayList<>();
        Map<Segment, Integer> par = new HashMap<>();
        float plancher = tous.isEmpty() ? 0 : tous.getFirst().note() * .4f;
        for (Trouve t : tous) {
            int deja = par.merge(t.s(), 1, Integer::sum);
            if (l.size() < nombre && deja <= (t.s().genre == Segment.Genre.COMMANDE ? 4 : 3)) {
                l.add(t);
            } else if (t.note() >= plancher && t.s().genre != Segment.Genre.COMMANDE) {
                autres.merge(prefixe(t.s().serveur) + (t.s().genre == Segment.Genre.DOC ? "doc:" : "") + t.s().nom, 1, Integer::sum);
            } else if (l.size() >= nombre) {
                break;
            }
        }
        return l;
    }

    /** Vrai si cette entrée ne se dit pas aux joueurs. */
    private boolean tue(Segment s, int i) {
        return s.genre == Segment.Genre.COMMANDE ? !s.textes[i].contains(OUVERTE) : tri.tu(s.entrees[i]);
    }

    /** Le numéro d'un mot, ou celui du mot le plus courant à une faute près. */
    private int connu(String m, Etat e) {
        int n = dictionnaire.connu(m);
        if (n >= 0 && n < e.frequences.length && e.frequences[n] > 0 || m.length() < 5) {
            return n;
        }
        int meilleur = -1;
        int combien = 0;
        for (String v : voisins(m)) {
            int k = dictionnaire.connu(v);
            if (k >= 0 && k < e.frequences.length && e.frequences[k] > combien) {
                meilleur = k;
                combien = e.frequences[k];
            }
        }
        return meilleur;
    }

    private static Set<String> voisins(String m) {
        Set<String> l = new HashSet<>();
        String lettres = "abcdefghijklmnopqrstuvwxyz";
        for (int i = 0; i <= m.length(); i++) {
            String a = m.substring(0, i);
            String b = m.substring(i);
            if (!b.isEmpty()) {
                l.add(a + b.substring(1));
            }
            if (b.length() > 1) {
                l.add(a + b.charAt(1) + b.charAt(0) + b.substring(2));
            }
            for (char c : lettres.toCharArray()) {
                l.add(a + c + b);
                if (!b.isEmpty()) {
                    l.add(a + c + b.substring(1));
                }
            }
        }
        return l;
    }

    private String reference(Trouve t) {
        Segment s = t.s();
        return switch (s.genre) {
            case REGLAGE -> prefixe(s.serveur) + s.nom + "#" + s.entrees[t.i()];
            case DOC -> "doc:" + s.nom + "#" + s.entrees[t.i()];
            case COMMANDE -> prefixe(s.serveur) + "commande:" + s.entrees[t.i()];
        };
    }

    private Reponse reponse(Trouve t, boolean joueurs) {
        Segment s = t.s();
        String ref = reference(t);
        if (s.genre == Segment.Genre.COMMANDE) {
            String texte = s.textes[t.i()];
            int fin = texte.indexOf(" : ") > 0 ? texte.indexOf(" : ") : texte.indexOf(" [");
            // « /hdv (/ah) : Ouvre l'hôtel des ventes [SHAuctions, ouverte aux joueurs] » : la commande elle-même est sa référence
            return new Reponse(prefixe(s.serveur) + texte.substring(0, fin), court(texte.substring(fin), 230), "");
        }
        if (s.genre == Segment.Genre.DOC) {
            return new Reponse(ref, "", court(Documentation.nu(s.textes[t.i()].replaceAll("(?m)^\\|?[-|: ]+\\|?$", "").replace('|', ' ')), 190));
        }
        Dossier d = dossier(s.serveur);
        Arbre a = d == null ? null : arbre(d, s.nom);
        if (a == null) {
            return new Reponse(ref, "", "");
        }
        Arbre.Noeud n = a.proche(s.entrees[t.i()]);
        String sens = (n.commentaire + " " + a.sens.getOrDefault(n.chemin, "")).strip();
        if (sens.isEmpty()) {
            Arbre.Noeud p = n.chemin.indexOf('.') < 0 ? a.racine : a.proche(n.chemin.substring(0, n.chemin.lastIndexOf('.')));
            sens = p == a.racine ? "" : p.commentaire;
        }
        String quoi;
        if (n.valeur != null) {
            quoi = " = " + (n.valeur.isEmpty() ? "(vide)" : court(Mots.visible(joueurs ? n.montree(tri::tu) : n.montree()), 100));
        } else {
            String nom = court(Mots.visible(nomDuJeu(n) + " " + nomsDe(n, joueurs)), 90);
            quoi = " (" + reglages(n.feuilles) + ")" + (nom.isEmpty() ? "" : " « " + nom + " »");
        }
        return new Reponse(ref, joueurs ? tri.taire(quoi) : quoi, court(joueurs ? tri.taire(sens) : sens, 170));
    }

    /** Ce que les joueurs lisent de cette section : noms, titres, descriptions. */
    private String nomsDe(Arbre.Noeud n, boolean joueurs) {
        StringBuilder noms = new StringBuilder();
        ramasser(n, n.chemin.length(), noms, new StringBuilder(), Map.of(), joueurs ? tri::tu : RIEN_A_TAIRE);
        return noms.toString();
    }

    // ------------------------------------------------------------------ lecture

    /**
     * Ce que désigne une référence, tel que c'est écrit, avec son sens, sa valeur d'origine et la façon de l'appliquer.
     *
     * @param max caractères du réglage au plus ; au-delà, ses sous-sections sont énumérées
     */
    public String lire(String reference, Public pour, int max) {
        String t = lire(reference.strip(), pour.exclus(), pour.joueurs(), max);
        return pour.joueurs() ? tri.taire(t) : t;
    }

    private String lire(String reference, List<String> exclus, boolean joueurs, int max) {
        String r = reference;
        if (r.startsWith("doc:")) {
            return joueurs ? PAS_AUX_JOUEURS : page(r.substring(4), max);
        }
        Dossier d = dossiers.getFirst();
        int deux = r.indexOf(':');
        if (deux > 0 && dossier(r.substring(0, deux)) != null) {
            d = dossier(r.substring(0, deux));
            r = r.substring(deux + 1);
        }
        if (r.startsWith("commande:") || r.startsWith("/")) {
            String c = commande(d, r.replaceFirst("^commande:", ""));
            return joueurs && !c.contains(OUVERTE) ? PAS_AUX_JOUEURS : c;
        }
        r = r.replace('\\', '/').replaceFirst("^(?:.*/)?plugins/", "");
        int diese = r.indexOf('#');
        String fichier = diese < 0 ? r : r.substring(0, diese);
        String chemin = diese < 0 ? "" : r.substring(diese + 1).strip();
        if (joueurs && (tri.tu(fichier) || tri.tu(chemin))) {
            return PAS_AUX_JOUEURS;
        }
        if (fichier.indexOf('/') < 0) {
            return plugin(d, fichier, exclus, joueurs);
        }
        Path p = permis(d, fichier, exclus);
        if (p == null) {
            return "Introuvable : « " + fichier + " » n'est pas un fichier de réglages d'un plugin installé" + proches(d, fichier) + ".";
        }
        Arbre a;
        try {
            a = arbreOuErreur(d, fichier, p);
        } catch (IllegalArgumentException | IOException e) {
            return "Fichier illisible, " + e.getMessage() + " : le plugin tourne avec ses anciens réglages ou ceux d'origine.";
        }
        return reglage(d, fichier, a, chemin, joueurs, max);
    }

    private String reglage(Dossier d, String fichier, Arbre a, String chemin, boolean joueurs, int max) {
        String plugin = fichier.substring(0, fichier.indexOf('/'));
        Arbre.Noeud n = chemin.isEmpty() ? a.racine : a.proche(chemin);
        StringBuilder s = new StringBuilder(prefixe(d.serveur)).append(fichier);
        if (n != a.racine) {
            s.append('#').append(n.chemin);
        }
        if (!chemin.isEmpty() && !n.chemin.equals(chemin)) {
            s.append(" (« ").append(chemin).append(" » n'existe pas, voici ").append(n == a.racine ? "le fichier" : "la section la plus proche").append(')');
        }
        s.append('\n');
        Map<String, String> sens = a.sens;
        if (n == a.racine) {
            String contenu = documentation.fichier(plugin, fichier.substring(plugin.length() + 1));
            s.append(contenu.isEmpty() ? "" : contenu + "\n");
        }
        String texte = n == a.racine && n.feuilles > BLOC ? null : a.extrait(n, joueurs ? tri::tu : RIEN_A_TAIRE);
        if (texte != null && texte.length() <= max) {
            s.append(texte).append('\n');
        } else if (n.valeur != null) {
            // une très longue liste n'a pas de partie à nommer : son début, et sa taille
            s.append(court(texte, max)).append("\n(coupé : ").append(texte.lines().count()).append(" lignes en tout)\n");
        } else {
            enumerer(n == a.racine ? a.entete(1_800) : n.commentaire, n, sens, joueurs, s, max);
        }
        if (n != a.racine) {
            StringBuilder doc = new StringBuilder();
            sens.forEach((o, t) -> {
                if ((o.equals(n.chemin) || o.startsWith(n.chemin + ".") || n.chemin.startsWith(o + ".")) && doc.length() < 1_500 && (!joueurs || !tri.tu(o))) {
                    doc.append("- ").append(o).append(" : ").append(t).append('\n');
                }
            });
            if (!doc.isEmpty()) {
                s.append("Documentation :\n").append(doc);
            }
            String origine = joueurs ? "" : origine(d, fichier, a, n);
            if (!origine.isEmpty()) {
                s.append(origine).append('\n');
            }
        }
        return joueurs ? s.toString().stripTrailing() : s.append(application(d, plugin, a)).toString();
    }

    /** Une grande section : le nom de ce qu'elle range, avec la valeur ou le nombre de réglages et le sens de chacun. */
    private void enumerer(String entete, Arbre.Noeud n, Map<String, String> sens, boolean joueurs, StringBuilder s, int max) {
        if (!entete.isEmpty()) {
            s.append(entete).append('\n');
        }
        s.append(reglages(n.feuilles)).append(", lisez la partie voulue par son chemin :\n");
        int debut = s.length();
        int restent = n.enfants.size();
        for (Arbre.Noeud e : n.enfants) {
            if (s.length() - debut > max) {
                s.append("… et ").append(restent).append(" autres\n");
                break;
            }
            restent--;
            if (joueurs && tri.tu(e.cle)) {
                continue;
            }
            String t = court((e.commentaire + " " + sens.getOrDefault(e.chemin, "")).strip(), 140);
            String noms = e.valeur == null && t.isEmpty() ? (nomDuJeu(e) + " " + nomsDe(e, joueurs)).strip() : "";
            s.append("- ").append(e.cle).append(e.valeur == null ? " (" + e.feuilles + ")" : e.valeur.isEmpty() ? " = (vide)" : " = " + court(Mots.visible(joueurs ? e.montree(tri::tu) : e.montree()), 80))
                    .append(t.isEmpty() ? noms.isEmpty() ? "" : " « " + court(Mots.visible(noms), 70) + " »" : " — " + t).append('\n');
        }
    }

    /** Ce que l'équipe a changé dans ces réglages, d'après le fichier livré dans le jar. */
    private String origine(Dossier d, String fichier, Arbre a, Arbre.Noeud n) {
        String jar = d.dansLeJar(fichier);
        if (jar == null) {
            return "";
        }
        Map<String, String> livrees;
        try {
            livrees = Arbre.lire(fichier, jar).valeurs();
        } catch (IllegalArgumentException e) {
            return "";
        }
        List<String> changes = new ArrayList<>();
        int[] egaux = {0};
        a.valeurs().forEach((c, v) -> {
            if (!c.equals(n.chemin) && !c.startsWith(n.chemin + ".")) {
                return;
            }
            String o = livrees.get(c);
            if (o == null) {
                return;
            }
            if (o.equals(v)) {
                egaux[0]++;
            } else {
                changes.add(c + " (à l'origine " + (o.isEmpty() ? "vide" : court(Mots.visible(SansSecret.valeur(c, Arbre.nette(o))), 60)) + ")");
            }
        });
        if (changes.isEmpty()) {
            return egaux[0] == 0 ? "" : "Valeur d'origine du plugin.";
        }
        return "Changé par l'équipe : " + String.join(", ", changes.subList(0, Math.min(8, changes.size()))) + (changes.size() > 8 ? " et " + (changes.size() - 8) + " autres" : "") + ".";
    }

    /** La commande qui relit les réglages d'un plugin, écrite dans l'en-tête de son fichier ou sa documentation. */
    private String application(Dossier d, String plugin, Arbre a) {
        String commande = recharge(a == null ? "" : a.entete(6_000));
        if (commande == null) {
            Arbre config = arbre(d, plugin + "/config.yml");
            commande = config == null ? null : recharge(config.entete(6_000));
        }
        if (commande == null) {
            Documentation.Page p = documentation.page(Documentation.adresse(plugin));
            commande = p == null ? null : recharge(p.contenu());
        }
        if (commande == null) {
            Dossier.Jar j = d.installe(plugin);
            commande = j == null || j.recharge().isEmpty() ? null : j.recharge();
        }
        return commande == null ? "Pour l'appliquer : aucune commande de rechargement connue, au prochain démarrage du serveur."
                : "Pour l'appliquer : /" + commande + " (dans la console, sans « / »).";
    }

    private static String recharge(String texte) {
        Matcher m = RECHARGE.matcher(texte);
        return m.find() ? m.group(1) + m.group(2) + " " + m.group(3) : null;
    }

    private String page(String r, int max) {
        int diese = r.indexOf('#');
        String adresse = (diese < 0 ? r : r.substring(0, diese)).strip().toLowerCase(Locale.ROOT);
        Documentation.Page p = documentation.page(adresse);
        if (p == null) {
            return "Aucune page « " + adresse + " » dans la documentation.";
        }
        List<Documentation.Section> l = Documentation.sections(p);
        String titre = diese < 0 ? "" : r.substring(diese + 1).strip().replaceFirst(" \\(\\d+\\)$", "");
        for (Documentation.Section s : l) {
            if (!titre.isEmpty() && s.titre().equalsIgnoreCase(titre)) {
                return "doc:" + adresse + "#" + s.titre() + "\n" + court(SansSecret.texte(s.texte()), max);
            }
        }
        StringBuilder s = new StringBuilder("doc:" + adresse + " · " + p.titre() + "\n" + p.resume() + "\nSections, à lire par leur titre :\n");
        l.forEach(x -> s.append("- ").append(x.titre()).append(" (").append(x.texte().length()).append(" signes)\n"));
        return s.toString();
    }

    private String commande(Dossier d, String nom) {
        String n = nom.strip().toLowerCase(Locale.ROOT);
        n = n.startsWith("/") ? n.substring(1).split("\\s+")[0] : n.split("\\s+")[0];
        for (Segment s : etat.segments) {
            if (s.genre == Segment.Genre.COMMANDE && s.serveur.equals(d.serveur)) {
                for (String t : s.textes) {
                    int fin = t.indexOf(") : ") > 0 ? t.indexOf(") : ") : t.indexOf(" : ") > 0 ? t.indexOf(" : ") : t.indexOf(" [");
                    if (Arrays.asList(t.substring(0, fin < 0 ? t.length() : fin).split("[ (),]+")).contains("/" + n)) {
                        return t;
                    }
                }
            }
        }
        return "Aucune commande /" + n + " sur ce serveur.";
    }

    /** La fiche d'un plugin : son rôle, sa version, ses fichiers et ses commandes. */
    private String plugin(Dossier d, String nom, List<String> exclus, boolean joueurs) {
        Dossier.Jar j = d.installe(nom);
        List<Pattern> non = Tri.motifs(exclus);
        if (joueurs && Tri.un(non, (j == null ? nom : j.nom()) + "/config.yml")) {
            return PAS_AUX_JOUEURS;
        }
        List<Segment> fichiers = etat.segments.stream().filter(s -> s.genre == Segment.Genre.REGLAGE && s.serveur.equals(d.serveur)
                && s.nom.regionMatches(true, 0, nom + "/", 0, nom.length() + 1) && !Tri.un(non, s.nom) && (!joueurs || !tri.tu(s.nom))).toList();
        if (j == null && fichiers.isEmpty()) {
            return "Aucun plugin « " + nom + " » installé sur ce serveur" + proches(d, nom) + ".";
        }
        StringBuilder s = new StringBuilder();
        if (j != null) {
            s.append(j.nom()).append(' ').append(j.version()).append(" : ").append(role(j.nom(), j)).append('\n');
        }
        s.append("Fichiers :\n");
        fichiers.stream().limit(40).forEach(f -> {
            Arbre a = arbre(d, f.nom);
            s.append("- ").append(f.nom).append(a == null ? "" : " (" + reglages(a.racine.feuilles) + ") " + court(a.entete(400), 130)).append('\n');
        });
        if (fichiers.size() > 40) {
            s.append("… et ").append(fichiers.size() - 40).append(" autres\n");
        }
        StringBuilder c = new StringBuilder();
        for (Segment x : etat.segments) {
            if (x.genre == Segment.Genre.COMMANDE && x.serveur.equals(d.serveur)) {
                for (String t : x.textes) {
                    if (t.contains(" [" + (j == null ? nom : j.nom())) && c.length() < 3_000 && (!joueurs || t.contains(OUVERTE))) {
                        c.append("- ").append(court(t, 220)).append('\n');
                    }
                }
            }
        }
        if (!c.isEmpty()) {
            s.append("Commandes :\n").append(c);
        }
        if (joueurs) {
            return s.toString().stripTrailing();
        }
        Documentation.Page p = documentation.page(Documentation.adresse(nom));
        if (p != null) {
            s.append("Documentation : doc:").append(p.adresse()).append('\n');
        }
        return s.append(application(d, j == null ? nom : j.nom(), null)).toString();
    }

    // ------------------------------------------------------------------ fichiers

    /** Le chemin d'un fichier de réglages qu'on a le droit de lire, null sinon : les mêmes que ceux du catalogue. */
    private Path permis(Dossier d, String fichier, List<String> exclus) {
        try {
            Path p = d.racine.resolve(fichier).normalize();
            // « SHCrates/./crates/x.yml » ou « a/../b » : un détour échapperait aux motifs
            if (!p.startsWith(d.racine) || !d.racine.relativize(p).toString().replace('\\', '/').equals(fichier)) {
                return null;
            }
            String plugin = fichier.substring(0, fichier.indexOf('/'));
            if (!d.lisible(fichier, tri) || Tri.un(Tri.motifs(exclus), fichier) || !d.installes().isEmpty() && d.installe(plugin) == null) {
                return null;
            }
            // un lien pourrait mener hors du dossier des plugins
            return Files.isRegularFile(p) && Files.size(p) <= tri.octetsMax() && p.toRealPath().startsWith(d.racine.toRealPath()) ? p : null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private Arbre arbre(Dossier d, String fichier) {
        try {
            Path p = d.racine.resolve(fichier);
            return Files.isRegularFile(p) ? arbreOuErreur(d, fichier, p) : null;
        } catch (IOException | IllegalArgumentException e) {
            return null;
        }
    }

    private Arbre arbreOuErreur(Dossier d, String fichier, Path p) throws IOException {
        long date = Files.getLastModifiedTime(p).toMillis();
        long taille = Files.size(p);
        String cle = d.serveur + "|" + fichier;
        String plugin = fichier.substring(0, fichier.indexOf('/'));
        int doc = documentation.empreinte(plugin);
        Garde g = arbres.get(cle);
        if (g != null && g.date() == date && g.taille() == taille && g.documentation() == doc) {
            return g.arbre();
        }
        String t = lireTexte(p);
        if (Dossier.donnees(t)) {
            throw new IllegalArgumentException("il range des données de joueurs, pas des réglages");
        }
        Arbre a = Arbre.lire(fichier, t);
        a.sens = sens(plugin, fichier, a);
        arbres.put(cle, new Garde(date, taille, doc, a));
        return a;
    }

    private static String lireTexte(Path p) throws IOException {
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }

    private Dossier dossier(String serveur) {
        for (Dossier d : dossiers) {
            if (d.serveur.equalsIgnoreCase(serveur.strip())) {
                return d;
            }
        }
        return null;
    }

    private String prefixe(String serveur) {
        return dossiers.getFirst().serveur.equals(serveur) ? "" : serveur + ":";
    }

    private String role(String plugin, Dossier.Jar jar) {
        String r = documentation.role(plugin);
        return r.isEmpty() && jar != null ? jar.description() : r;
    }

    /** Le sens des options d'un fichier d'après la documentation. Une option de messages.yml n'y est jamais. */
    private Map<String, String> sens(String plugin, String fichier, Arbre a) {
        return fichier.endsWith("messages.yml") ? Map.of() : documentation.sens(plugin, a);
    }

    private String proches(Dossier d, String nom) {
        String debut = Mots.plat(nom.contains("/") ? nom.substring(0, nom.indexOf('/')) : nom);
        List<String> l = d.installes().stream().map(Dossier.Jar::nom).filter(x -> Mots.plat(x).contains(debut) || debut.contains(Mots.plat(x))).limit(5).toList();
        return l.isEmpty() ? "" : " (plugins au nom proche : " + String.join(", ", l) + ")";
    }

    private static String reglages(int n) {
        return n + (n > 1 ? " réglages" : " réglage");
    }

    /** Un texte coupé à cette longueur, jamais au milieu d'un emoji. */
    public static String court(String t, int max) {
        String s = t.strip();
        // jamais entre les deux moitiés d'un emoji
        return s.length() <= max ? s : s.substring(0, Character.isHighSurrogate(s.charAt(max - 1)) ? max - 1 : max).stripTrailing() + "…";
    }

    // ------------------------------------------------------------------ état

    /** Combien de plugins, de fichiers et d'entrées, la place prise en mémoire, et ce qui ne se lit pas. */
    public record Resume(int plugins, int fichiers, int entrees, int pages, int commandes, int mots, long octets, long le, long duree, Map<String, String> illisibles) {
    }

    public Resume resume() {
        Etat e = etat;
        long octets = dictionnaire.taille() * 90L + e.frequences.length * 4L;
        int fichiers = 0;
        int pages = 0;
        int commandes = 0;
        for (Segment s : e.segments) {
            octets += s.octets();
            switch (s.genre) {
                case REGLAGE -> fichiers++;
                case DOC -> pages++;
                case COMMANDE -> commandes += s.entrees.length;
            }
        }
        return new Resume(dossiers.stream().mapToInt(d -> d.installes().size()).sum(), fichiers, e.entrees, pages, commandes, dictionnaire.taille(), octets, e.le, e.duree, e.illisibles);
    }

    /** Chaque référence qui peut être lue, et la ligne que la recherche en montre : pour contrôler tout ce qui sort. */
    List<String[]> references() {
        List<String[]> l = new ArrayList<>();
        for (Segment s : etat.segments) {
            if (s.genre == Segment.Genre.REGLAGE) {
                l.add(new String[]{prefixe(s.serveur) + s.nom, ""});
            }
            for (int i = 0; i < s.entrees.length; i++) {
                Trouve t = new Trouve(s, i, 0);
                l.add(new String[]{reference(t), reponse(t, false).ligne()});
            }
        }
        return l;
    }

    /** Les plugins installés sur ce serveur. */
    public List<String> plugins() {
        return dossiers.getFirst().installes().stream().map(Dossier.Jar::nom).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    public boolean pret() {
        return etat.le > 0;
    }
}
