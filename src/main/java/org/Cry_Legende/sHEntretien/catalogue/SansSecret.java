package org.Cry_Legende.sHEntretien.catalogue;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ce qui ne sort jamais du catalogue : mots de passe, clés, jetons, webhooks, identifiants dans une adresse et adresses IP. Un réglage se
 * juge à son nom et à sa valeur ensemble : « cle: Rare » (la clé d'une box) et « tokens: 10 » (un gain) restent lisibles.
 */
public final class SansSecret {

    public static final String MASQUE = "«masqué»";

    /** Ce qu'un chemin laisse craindre de sa valeur, du moins au plus. */
    private static final int RIEN = 0;
    private static final int DOUTEUX = 1;
    private static final int SECRET = 2;
    private static final int MOT_DE_PASSE = 3;
    private static final int PHRASE_DE_PASSE = 4;
    private static final Map<String, Integer> NOMS = new ConcurrentHashMap<>();

    /** Noms sous lesquels il n'y a que des mots de passe. */
    private static final Pattern NOM_DE_PASSE = Pattern.compile("(?i)passw|passphrase|mot.?de.?passe|mdp|\\bpwd\\b|_pwd|^pass$");
    /** Le nom même d'un mot de passe : sa valeur se cache aussi quand elle a des espaces. */
    private static final Pattern PASSE = Pattern.compile("(?i)pass|password|passwd|passphrase|pwd|mdp|mot.?de.?passe");
    /** Noms dont la valeur, si c'est un seul mot, est un secret. */
    private static final Pattern NOM_DE_SECRET = Pattern.compile("(?i)secret|token|jeton|webhook|credential|authorization|(?:api|private|bot|server|license|licence|site|access"
            + "|encryption|signing).?key|cl[eé].?(?:api|priv|secr|acc)|licen[cs]e.?cl[eé]|^(?:k1|k2|salt)$");
    /** Noms qui peuvent en cacher un, ou une section qui en range (« cles.mineskin »). */
    private static final Pattern NOM_DOUTEUX = Pattern.compile("(?i)key|cle|clé|auth|session|cookie|salt|private|licen[cs]e|serial|hash|signature|identifiant|user.?name|^id$");
    /** Allure d'une clé tirée au hasard : d'un seul tenant, lettres et chiffres mêlés, ou très longue. */
    private static final Pattern HASARD = Pattern.compile("(?=(?:[^0-9]*[0-9]){2})(?=(?:[^A-Za-z]*[A-Za-z]){2})[A-Za-z0-9_+/=.~\\-]{8,}"
            + "|(?=(?:[^A-Z]*[A-Z]){3})(?=(?:[^a-z]*[a-z]){3})[A-Za-z0-9+/=_\\-]{20,}|[A-Za-z0-9]{24,}");

    /** Secrets reconnaissables à leur forme, quel que soit le nom du réglage. */
    private static final Pattern FORME = Pattern.compile("(?i)https?://(?:[^\\s\"']*/)?(?:api/)?webhooks?/[^\\s\"']+"
            + "|sk-ant-[a-z0-9_\\-]{8,}|sk-[a-z0-9]{20,}|gh[pousr]_[a-z0-9]{20,}|xox[abp]-[a-z0-9-]{10,}|eyJ[a-z0-9_\\-]{10,}\\.[a-z0-9_\\-]{10,}\\.[a-z0-9_\\-]*"
            + "|(?<=://)[^\\s/:@\"']*:[^\\s/@\"']+(?=@)|(?<=[?&](?:password|pass|pwd|token|key|secret)=)[^&\\s\"']+"
            + "|-----BEGIN [A-Z ]*PRIVATE KEY-----");
    /** Longue suite d'un seul tenant : clé, empreinte, image. Aucune ne sert à lire un réglage. */
    private static final Pattern LONGUE = Pattern.compile("(?<![A-Za-z0-9+/_\\-])(?=[A-Za-z0-9+/_\\-]*[0-9])(?=[A-Za-z0-9+/_\\-]*[A-Za-z])[A-Za-z0-9+/]{32,}={0,2}(?![A-Za-z0-9+/_\\-])");
    /** Adresse d'ailleurs que cette machine et son réseau ; une plage écrite avec « /16 » est un réglage. */
    private static final Pattern ADRESSE = Pattern.compile("(?<![\\d.])(?!127\\.|0\\.0\\.0\\.0|10\\.|192\\.168\\.)(?:\\d{1,3}\\.){3}\\d{1,3}(?!\\d|\\.\\d|/\\d{1,2}(?!\\d))"
            + "|(?i)(?<![\\w:.])(?:(?:[0-9a-f]{1,4}:){5,7}[0-9a-f]{1,4}|(?:[0-9a-f]{1,4}:){2,6}:(?:[0-9a-f]{1,4}(?::[0-9a-f]{1,4})*)?)(?![\\w:])");
    /** Un secret laissé dans un commentaire : « # password: abc123 ». */
    private static final Pattern COMMENTAIRE = Pattern.compile("(?i)([\\w.\\-]*(?:passw|passphrase|mot.?de.?passe|mdp|secret|token|webhook|api.?key)[\\w.\\-]*[\"']?\\s*[:=]\\s*[\"']?)([^\\s,;)\"']+)");

    /** « clé: valeur » sur une ligne, dans une liste ou non. */
    private static final Pattern PAIRE = Pattern.compile("^(\\s*(?:- )?[\"']?)([^\"'=:#\\s][^\"'=:#]*?)([\"']?\\s*[:=]\\s*)(\\S.*)$");
    /** La même dans une accolade : {@code {hote: a, password: b}}. */
    private static final Pattern PAIRE_EN_LIGNE = Pattern.compile("([{,]\\s*[\"']?)([^\"'{}\\[\\]:=,]++)([\"']?\\s*[:=]\\s*)(\"(?:[^\"\\\\]|\\\\.)*+\"|'[^']*+'|[^\"'{}\\[\\],\\s][^{}\\[\\],]*+)");

    private SansSecret() {
    }

    /**
     * Ce qu'un chemin laisse craindre de sa valeur, à donner à {@link #secret(int, String)} pour chaque élément d'une liste. Le dernier nom
     * dit le plus ; un nom au-dessus fait seulement douter.
     */
    static int crainte(String chemin) {
        int crainte = RIEN;
        int debut = 0;
        for (int point = chemin.indexOf('.'); point >= 0; point = chemin.indexOf('.', debut)) {
            crainte = crainte == RIEN && nom(chemin.substring(debut, point)) != RIEN ? DOUTEUX : crainte;
            debut = point + 1;
        }
        return Math.max(crainte, nom(chemin.substring(debut)));
    }

    /** Le même nom revient dans des centaines de fichiers : il est jugé une fois. */
    private static int nom(String nom) {
        Integer vu = NOMS.get(nom);
        if (vu == null) {
            vu = PASSE.matcher(nom).matches() ? PHRASE_DE_PASSE : NOM_DE_PASSE.matcher(nom).find() ? MOT_DE_PASSE : NOM_DE_SECRET.matcher(nom).find() ? SECRET
                    : NOM_DOUTEUX.matcher(nom).find() ? DOUTEUX : RIEN;
            if (NOMS.size() > 100_000) {
                NOMS.clear();
            }
            NOMS.put(nom, vu);
        }
        return vu;
    }

    /** Vrai si la valeur rangée à ce chemin ({@code mysql.password}), ou cet élément de sa liste, ne doit pas être montrée. */
    public static boolean secret(String chemin, String valeur) {
        return secret(crainte(chemin), valeur);
    }

    static boolean secret(int crainte, String valeur) {
        if (crainte == RIEN) {
            return false;
        }
        String v = valeur.strip();
        if (v.length() < 2 || v.equalsIgnoreCase("true") || v.equalsIgnoreCase("false") || v.equals("null")) {
            return false;
        }
        if (v.chars().anyMatch(Character::isWhitespace)) {
            // une phrase de passe, ou plusieurs lignes ; ailleurs, un texte où le mot est cité
            return crainte == PHRASE_DE_PASSE;
        }
        return switch (crainte) {
            case MOT_DE_PASSE, PHRASE_DE_PASSE -> true;
            case SECRET -> v.length() >= 4 && !v.startsWith("%") && !v.chars().allMatch(c -> Character.isDigit(c) || c == '.' || c == '-');
            default -> HASARD.matcher(v).matches();
        };
    }

    /** La valeur d'un réglage, prête à être montrée. */
    public static String valeur(String chemin, String valeur) {
        return secret(chemin, valeur) ? MASQUE : texte(valeur);
    }

    /** Un texte libre (commentaire, message), sans les secrets qui se reconnaissent à leur forme. */
    public static String texte(String t) {
        int n = t.length();
        // presque aucun texte n'en porte : un coup d'œil dit lesquels regarder de près
        int suite = 0;
        int plusLongue = 0;
        int points = 0;
        int deuxPoints = 0;
        for (int i = 0; i < n; i++) {
            char c = t.charAt(i);
            suite = c < 128 && (Character.isLetterOrDigit(c) || c == '+' || c == '/') ? suite + 1 : 0;
            plusLongue = Math.max(plusLongue, suite);
            points += c == '.' && i > 0 && Character.isDigit(t.charAt(i - 1)) ? 1 : 0;
            deuxPoints += c == ':' ? 1 : 0;
        }
        String s = t;
        if (n >= 12 && (t.indexOf('=') >= 0 || t.contains("://") || t.contains("sk-") || t.contains("gh") || t.contains("xox") || t.contains("eyJ") || t.contains("-----BEGIN"))) {
            s = FORME.matcher(s).replaceAll(MASQUE);
        }
        if (plusLongue >= 32) {
            s = LONGUE.matcher(s).replaceAll("«…»");
        }
        return points >= 3 || deuxPoints >= 2 ? ADRESSE.matcher(s).replaceAll("«adresse»") : s;
    }

    /** Une ligne de fichier, dont la clé n'est peut-être connue que d'elle (accolades, texte qui ressemble à un réglage). */
    public static String ligne(String ligne) {
        Matcher m = PAIRE.matcher(ligne);
        if (m.matches() && secret(m.group(2).strip(), nue(m.group(4)))) {
            return m.group(1) + m.group(2) + m.group(3) + MASQUE;
        }
        String l = ligne.indexOf('{') < 0 ? ligne : PAIRE_EN_LIGNE.matcher(ligne).replaceAll(p -> Matcher.quoteReplacement(
                secret(p.group(2).strip(), nue(p.group(4))) ? p.group(1) + p.group(2) + p.group(3) + MASQUE : p.group()));
        return texte(l);
    }

    private static String nue(String valeur) {
        String v = valeur.strip();
        int diese = v.indexOf(" #");
        v = diese > 0 ? v.substring(0, diese).strip() : v;
        return v.length() > 1 && (v.charAt(0) == '"' || v.charAt(0) == '\'') && v.charAt(v.length() - 1) == v.charAt(0) ? v.substring(1, v.length() - 1) : v;
    }

    /** Un commentaire : un ancien mot de passe y est parfois resté. */
    public static String commentaire(String t) {
        return texte(COMMENTAIRE.matcher(t).replaceAll(m -> Matcher.quoteReplacement(HASARD.matcher(m.group(2)).matches() ? m.group(1) + MASQUE : m.group())));
    }
}
