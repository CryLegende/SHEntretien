package org.Cry_Legende.sHEntretien;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reconnaît une panne d'après une ligne de console. Avec une exception : le plugin, la classe de l'exception d'origine et les
 * premières lignes de pile qui appartiennent à un plugin, sans numéro de ligne (il change à chaque version). Sans exception,
 * ou sans aucun plugin dans la pile : le message débarrassé de ce qui varie (nombres, UUID, pseudos, coordonnées, adresses).
 * Un seul fil s'en sert.
 */
final class LecteurPannes {

    /** Le plugin d'où vient une panne et sa version. */
    record Origine(String plugin, String version) {
    }

    /** Les plugins du serveur, par nom de chargeur de classes (leur fichier) et par nom de journal. */
    record Plugins(Map<String, Origine> parChargeur, Map<String, Origine> parJournal, String versionServeur) {
    }

    /**
     * Ce qu'une ligne dit de sa panne.
     *
     * @param cle      ce qui la reconnaît
     * @param autreCle la même sans remplacer les pseudos, null si le message n'en a pas : un joueur qui porte le nom d'un mot
     *                 courant ne fait pas passer une panne connue pour nouvelle
     * @param cadres   premières lignes de pile du plugin, ou du serveur s'il n'y en a aucune
     * @param deNous   vrai quand la ligne est écrite par un de nos plugins (voir {@link Masque#masquer(String, boolean)})
     */
    record Lecture(String cle, String autreCle, Origine origine, LigneConsole ligne, Throwable erreur, List<StackTraceElement> cadres, boolean deNous) {

        /** Première ligne du message puis l'exception d'origine, sans rien de secret, sur 200 caractères au plus. */
        String texte() {
            String texte = propre(ligne.message(), deNous);
            if (erreur != null) {
                texte += " · " + exception() + (erreur.getMessage() == null ? "" : ": " + propre(erreur.getMessage(), false));
            }
            return couper(texte, 200);
        }

        /** Le nom court de l'exception d'origine, vide sans exception. */
        String exception() {
            return erreur == null ? "" : nomCourt(erreur.getClass().getName());
        }

        /** « GuideMenu.ouvrir (GuideMenu.java:142) », vide sans pile. */
        String endroit() {
            if (cadres.isEmpty()) {
                return "";
            }
            StackTraceElement c = cadres.getFirst();
            return nomCourt(c.getClassName()) + "." + LAMBDA.matcher(c.getMethodName()).replaceAll("$1")
                    + (c.getFileName() == null ? "" : " (" + c.getFileName() + (c.getLineNumber() < 0 ? "" : ":" + c.getLineNumber()) + ")");
        }

        List<String> pile() {
            return cadres.stream().map(c -> c.getClassName() + "." + c.getMethodName()
                    + (c.getFileName() == null ? "" : " (" + c.getFileName() + (c.getLineNumber() < 0 ? "" : ":" + c.getLineNumber()) + ")")).toList();
        }
    }

    /** Lignes de pile dans la clé d'une panne, et gardées pour la montrer. */
    private static final int CADRES_CLE = 3;
    private static final int CADRES_GARDES = 6;
    /** Messages dont la clé reste sous la main : une erreur répétée en boucle ne se relit pas à chaque fois. */
    private static final int MESSAGES_GARDES = 256;

    private static final Pattern VARIABLE = Pattern.compile("(?i)" + Masque.UUID + "|(?<=@)[0-9a-f]{4,16}\\b|0x[0-9a-f]+"
            // une suite de nombres n'en fait qu'un : « 1 250,50 », « -12.5, 64, 300 », « 2026-12-23 »
            + "|-?\\d++(?:[\\s.,:;]*+-?\\d++)*+");
    private static final Pattern MOT = Pattern.compile("(?<!\\w)\\w{3,16}(?!\\w)");
    private static final Pattern BLANCS = Pattern.compile("\\s+");
    /** Une pile écrite ligne par ligne : seule la ligne qui l'annonce compte. */
    private static final Pattern SUITE = Pattern.compile("\\t|\\s*(?:at [^\\s(]+\\(|\\.\\.\\. \\d+ |Caused by: )");
    private static final Pattern LAMBDA = Pattern.compile("lambda\\$([^$]+)\\$\\d+");
    private static final Pattern NUMERO = Pattern.compile("\\$\\d+$");
    private static final Pattern JAR = Pattern.compile("(.+?)(?:[-_ ]v?(\\d[\\w.+-]*))?\\.jar", Pattern.CASE_INSENSITIVE);

    private record Cles(String cle, String autre) {
    }

    private final Predicate<String> pseudo;
    private final Predicate<String> notreJournal;
    private final Map<String, Cles> messages = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Cles> plusAncien) {
            return size() > MESSAGES_GARDES;
        }
    };

    /**
     * @param pseudo       vrai pour le pseudo d'un joueur connecté, ou parti depuis peu
     * @param notreJournal vrai pour le nom de journal d'un de nos plugins
     */
    LecteurPannes(Predicate<String> pseudo, Predicate<String> notreJournal) {
        this.pseudo = pseudo;
        this.notreJournal = notreJournal;
    }

    /** @return null pour une ligne qui ne dit rien par elle-même : un trait, ou la suite d'une autre (ligne de pile) */
    Lecture lire(LigneConsole l, Plugins plugins) {
        boolean deNous = notreJournal.test(l.journal());
        if (l.erreur() == null) {
            String premiere = l.premiereLigne();
            if (SUITE.matcher(premiere).lookingAt() || premiere.codePoints().noneMatch(Character::isLetter)) {
                return null;
            }
            Origine origine = origine(l.journal(), plugins);
            Cles cles = parMessage(origine.plugin(), l, "");
            return new Lecture(cles.cle(), cles.autre(), origine, l, null, List.of(), deNous);
        }
        List<Throwable> causes = causes(l.erreur());
        Throwable racine = causes.getLast();
        for (int i = causes.size() - 1; i >= 0; i--) {
            List<StackTraceElement> cadres = cadres(causes.get(i), plugins);
            if (!cadres.isEmpty()) {
                Origine origine = parChargeur(cadres.getFirst(), plugins);
                return new Lecture(empreinte(origine.plugin() + "\n" + racine.getClass().getName() + signature(cadres)), null,
                        origine, l, racine, cadres, deNous);
            }
        }
        // aucun plugin dans la pile : le message départage (« Could not load 'A.jar' », « Could not load 'B.jar' »)
        List<StackTraceElement> serveur = List.of(racine.getStackTrace()).stream().limit(CADRES_GARDES).toList();
        Origine origine = origine(l.journal(), plugins);
        Cles cles = parMessage(origine.plugin(), l, "\n" + racine.getClass().getName() + signature(serveur));
        return new Lecture(cles.cle(), cles.autre(), origine, l, racine, serveur, deNous);
    }

    private Cles parMessage(String plugin, LigneConsole l, String suite) {
        return messages.computeIfAbsent(plugin + "\n" + l.message() + suite, k -> {
            String propre = propre(l.message(), notreJournal.test(l.journal()));
            String sansPseudos = remplacerPseudos(propre);
            return new Cles(empreinte(plugin + "\n" + normaliser(sansPseudos) + suite),
                    sansPseudos.equals(propre) ? null : empreinte(plugin + "\n" + normaliser(propre) + suite));
        });
    }

    /** Première ligne d'un texte, sans rien de secret. */
    private static String propre(String texte, boolean deNous) {
        return Masque.masquer(couper(Masque.lisible(LigneConsole.premiereLigne(texte)).strip(), 1000), deNous);
    }

    private String remplacerPseudos(String texte) {
        UnaryOperator<String> remplacer = mot -> pseudo.test(mot) ? "<joueur>" : mot;
        return MOT.matcher(texte).replaceAll(m -> Matcher.quoteReplacement(remplacer.apply(m.group())));
    }

    private static String normaliser(String texte) {
        return BLANCS.matcher(VARIABLE.matcher(texte).replaceAll("#")).replaceAll(" ").strip();
    }

    /** L'exception puis ses causes, la dernière est celle d'origine. */
    private static List<Throwable> causes(Throwable erreur) {
        List<Throwable> causes = new ArrayList<>();
        for (Throwable t = erreur; t != null && causes.size() < 16 && !causes.contains(t); t = t.getCause()) {
            causes.add(t);
        }
        return causes;
    }

    private static List<StackTraceElement> cadres(Throwable t, Plugins plugins) {
        List<StackTraceElement> cadres = new ArrayList<>();
        for (StackTraceElement e : t.getStackTrace()) {
            if (parChargeur(e, plugins) != null) {
                cadres.add(e);
                if (cadres.size() == CADRES_GARDES) {
                    break;
                }
            }
        }
        return cadres;
    }

    private static String signature(List<StackTraceElement> cadres) {
        StringBuilder signature = new StringBuilder();
        for (StackTraceElement c : cadres.subList(0, Math.min(CADRES_CLE, cadres.size()))) {
            String classe = c.getClassName();
            int genere = classe.indexOf("$$Lambda");
            signature.append('\n').append(genere < 0 ? classe : classe.substring(0, genere)).append('.')
                    .append(NUMERO.matcher(c.getMethodName()).replaceAll(""));
        }
        return signature.toString();
    }

    /** Le plugin de cette ligne de pile, null si elle n'est pas à un plugin. Le serveur nomme leur chargeur d'après leur fichier. */
    static Origine parChargeur(StackTraceElement e, Plugins plugins) {
        String chargeur = e.getClassLoaderName();
        if (chargeur == null) {
            return null;
        }
        Origine connu = plugins.parChargeur().get(chargeur);
        if (connu != null) {
            return connu;
        }
        // un plugin arrêté pendant son chargement n'est pas dans la liste du serveur : son fichier le nomme
        Matcher jar = JAR.matcher(chargeur);
        return jar.matches() ? new Origine(jar.group(1), jar.group(2) == null ? "" : jar.group(2)) : null;
    }

    private static Origine origine(String journal, Plugins plugins) {
        Origine connu = plugins.parJournal().get(journal);
        if (connu != null) {
            return connu;
        }
        if (journal.isEmpty() || journal.equals("Minecraft")) {
            return new Origine("Serveur", plugins.versionServeur());
        }
        return journal.indexOf('.') < 0 ? new Origine(journal, "") : new Origine("Serveur (" + nomCourt(journal) + ")", plugins.versionServeur());
    }

    static String nomCourt(String classe) {
        return classe.substring(classe.lastIndexOf('.') + 1);
    }

    /** Le texte sur « max » caractères au plus, sans couper un émoji en deux. */
    static String couper(String texte, int max) {
        if (texte.length() <= max) {
            return texte;
        }
        int fin = max - 1;
        return texte.substring(0, Character.isHighSurrogate(texte.charAt(fin - 1)) ? fin - 1 : fin) + "…";
    }

    private static String empreinte(String signature) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(signature.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(h, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
