package org.Cry_Legende.sHEntretien.catalogue;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Découpe un texte en mots comparables : sans accents, majuscules, couleurs ni balises, « coopAutorise » en deux mots, le pluriel et la
 * conjugaison retirés, et le mot des joueurs (« thune », « gen ») changé en celui du jeu.
 */
public final class Mots {

    private static final Set<String> VIDES = Set.of("les", "des", "une", "un", "le", "la", "de", "du", "et", "ou", "en", "au", "aux", "pour", "avec",
            "dans", "sur", "par", "pas", "est", "sont", "que", "qui", "quoi", "quel", "quelle", "quels", "quelles", "comment", "combien", "faire", "fait",
            "peut", "peux", "on", "il", "elle", "je", "tu", "nous", "vous", "mon", "ma", "mes", "ton", "ta", "tes", "son", "sa", "ses", "ce", "cet",
            "cette", "ces", "ne", "plus", "moins", "tout", "tous", "avoir", "etre", "the", "and", "for", "how", "what", "svp", "stp", "ca", "mt", "qu",
            "of", "to", "is", "in", "as", "ai", "faut", "sert", "servent", "donne", "donner", "marche", "marchent", "trouve", "trouver", "sh");

    /** Terminaisons retirées, la plus longue d'abord : ce qui reste n'est pas un mot, seulement une forme commune. */
    private static final String[] FINS = {"ements", "ement", "ations", "ation", "ments", "ment", "euses", "euse", "eurs", "eur", "ees", "ee", "es", "er",
            "ez", "s", "x", "e"};

    /** Mot trop long pour être cherché : image en base64, identifiant. */
    private static final int LONGUEUR_MAX = 40;

    /** Racines qui sont un autre mot : « spawner » n'est pas le spawn, une vente n'est pas le vent. */
    private static final Set<String> AUTRES_MOTS = Set.of("spawn", "vent", "class");

    /** Petites capitales des menus et lettres d'un autre alphabet qui leur ressemblent, puis la lettre qu'on y lit. */
    private static final String PETITES = "ᴀʙᴄᴅᴇғꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫꞯʀѕꜱᴛᴜᴠᴡхʏᴢ";
    private static final String LUES = "abcdeffghijklmnopqqrsstuvwxyz";

    private final Map<String, String> synonymes;

    /** @param synonymes mot du jeu → ses autres noms, séparés par des virgules */
    public Mots(Map<String, String> synonymes) {
        Map<String, String> m = new HashMap<>();
        synonymes.forEach((jeu, autres) -> {
            String cible = plat(jeu).strip();
            for (String autre : autres.split(",")) {
                String a = plat(autre).strip();
                if (!a.isEmpty() && !a.contains(" ")) {
                    m.put(a, cible);
                }
            }
            // le mot du jeu garde sa forme entière, et tout ce qui en dérive y mène
            m.put(cible, cible);
            m.putIfAbsent(cible + "s", cible);
            String court = sansFin(cible);
            if (!AUTRES_MOTS.contains(court)) {
                m.putIfAbsent(court, cible);
            }
        });
        this.synonymes = Map.copyOf(m);
    }

    /** En minuscules et sans accents. */
    public static String plat(String t) {
        String s = enLettres(t).toLowerCase(Locale.ROOT);
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) > 127) {
                return Normalizer.normalize(s.replace("œ", "oe").replace("æ", "ae"), Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
            }
        }
        return s;
    }

    /** Les petites capitales en lettres ordinaires. */
    static String enLettres(String t) {
        StringBuilder s = null;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            int k = c < 256 ? -1 : PETITES.indexOf(c);
            if (k >= 0) {
                s = s == null ? new StringBuilder(t) : s;
                s.setCharAt(i, LUES.charAt(k));
            }
        }
        return s == null ? t : s.toString();
    }

    /** La forme commune d'un mot déjà plat. */
    String racine(String mot) {
        String m = synonymes.get(mot);
        if (m != null) {
            return m;
        }
        m = sansFin(mot);
        return synonymes.getOrDefault(m, m);
    }

    private static String sansFin(String mot) {
        if (mot.length() > 4) {
            for (String fin : FINS) {
                if (mot.endsWith(fin) && mot.length() - fin.length() >= 3) {
                    return mot.substring(0, mot.length() - fin.length());
                }
            }
        }
        return mot;
    }

    /** Les mots d'un texte, dans l'ordre, répétitions comprises. */
    public List<String> de(String texte) {
        List<String> l = new ArrayList<>();
        chaque(texte, Integer.MAX_VALUE, l::add);
        return l;
    }

    /** Donne à {@code suite} chaque mot de {@code texte}, {@code max} au plus. */
    void chaque(String texte, int max, Consumer<String> suite) {
        int n = texte.length();
        int donnes = 0;
        StringBuilder mot = new StringBuilder(24);
        char avant = ' ';
        for (int i = 0; i <= n && donnes < max; i++) {
            char c = i < n ? texte.charAt(i) : ' ';
            int saut = i < n ? sansTexte(texte, i) : 0;
            if (saut > 0) {
                c = ' ';
                i += saut - 1;
            }
            boolean lettre = Character.isLetterOrDigit(c);
            // « coopAutorise », « SHKoth » : un mot commence à la majuscule
            boolean coupe = lettre && Character.isUpperCase(c) && !mot.isEmpty() && (Character.isLowerCase(avant)
                    || i + 1 < n && Character.isLowerCase(texte.charAt(i + 1)) && Character.isUpperCase(avant));
            if (!lettre || coupe) {
                if (rendre(mot, suite)) {
                    donnes++;
                }
                mot.setLength(0);
            }
            if (lettre) {
                mot.append(c);
            }
            avant = c;
        }
    }

    private boolean rendre(StringBuilder mot, Consumer<String> suite) {
        if (mot.length() < 2 || mot.length() > LONGUEUR_MAX) {
            return false;
        }
        String m = plat(mot.toString());
        if (VIDES.contains(m)) {
            return false;
        }
        suite.accept(racine(m));
        return true;
    }

    /** Longueur d'un code de couleur ou d'une balise qui commence ici, 0 sinon. */
    private static int sansTexte(String t, int i) {
        char c = t.charAt(i);
        int n = t.length();
        if ((c == '&' || c == '§') && i + 1 < n) {
            char d = t.charAt(i + 1);
            if (d == '#' && i + 8 <= n && hexa(t, i + 2, 6)) {
                return 8;
            }
            return "0123456789abcdefklmnorxABCDEFKLMNORX".indexOf(d) >= 0 ? 2 : 0;
        }
        if (c == '<') {
            for (int j = i + 1; j < n && j < i + 60; j++) {
                char d = t.charAt(j);
                if (d == '>') {
                    return j > i + 1 ? j - i + 1 : 0;
                }
                if (!Character.isLetterOrDigit(d) && "_-:#/'\"".indexOf(d) < 0) {
                    return 0;
                }
            }
        }
        return 0;
    }

    private static boolean hexa(String t, int debut, int nombre) {
        for (int i = debut; i < debut + nombre; i++) {
            if (Character.digit(t.charAt(i), 16) < 0) {
                return false;
            }
        }
        return true;
    }

    /** Un texte tel qu'un humain le lit : couleurs et balises retirées, blancs réunis, petites capitales en lettres. */
    public static String visible(String brut) {
        String texte = enLettres(brut);
        StringBuilder s = new StringBuilder(texte.length());
        for (int i = 0; i < texte.length(); i++) {
            int saut = sansTexte(texte, i);
            // une balise de texte (« <montant> ») se lit, une balise de couleur non
            if (saut > 0 && !(texte.charAt(i) == '<' && !couleur(texte.substring(i + 1, i + saut - 1)))) {
                i += saut - 1;
                continue;
            }
            char c = texte.charAt(i);
            s.append(Character.isWhitespace(c) || c == ' ' ? ' ' : c);
        }
        return s.toString().replaceAll(" {2,}", " ").strip();
    }

    private static boolean couleur(String balise) {
        String b = balise.startsWith("/") ? balise.substring(1) : balise;
        return b.startsWith("#") || b.contains(":") || Set.of("black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple", "gold", "gray",
                "dark_gray", "blue", "green", "aqua", "red", "light_purple", "yellow", "white", "bold", "b", "italic", "i", "em", "underlined", "u",
                "strikethrough", "st", "obfuscated", "obf", "reset", "gradient", "rainbow", "color", "newline", "br").contains(b.toLowerCase(Locale.ROOT));
    }
}
