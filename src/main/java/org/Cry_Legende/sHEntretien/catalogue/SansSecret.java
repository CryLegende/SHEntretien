package org.Cry_Legende.sHEntretien.catalogue;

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

    /** Noms sous lesquels il n'y a que des mots de passe. */
    private static final Pattern NOM_DE_PASSE = Pattern.compile("(?i)passw|passphrase|mot.?de.?passe|mdp|\\bpwd\\b|_pwd|^pass$");
    /** Le nom même d'un mot de passe : sa valeur se cache aussi quand elle a des espaces. */
    private static final Pattern PASSE = Pattern.compile("(?i)(?:^|\\.)(?:pass|password|passwd|passphrase|pwd|mdp|mot.?de.?passe)$");
    /** Noms dont la valeur, si c'est un seul mot, est un secret. */
    private static final Pattern NOM_DE_SECRET = Pattern.compile("(?i)secret|token|jeton|webhook|credential|authorization|(?:api|private|bot|server|license|licence|site|access"
            + "|encryption|signing).?key|cl[eé].?(?:api|priv|secr|acc)|licen[cs]e.?cl[eé]|^(?:k1|k2|salt)$");
    /** Noms qui peuvent en cacher un, où qu'ils soient dans le chemin (« cles.mineskin »). */
    private static final Pattern NOM_DOUTEUX = Pattern.compile("(?i)key|cle|clé|auth|session|cookie|salt|private|licen[cs]e|serial|hash|signature|identifiant|user.?name|(?:^|\\.)id$");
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

    private static int soupcon(String chemin) {
        String nom = chemin.substring(chemin.lastIndexOf('.') + 1);
        return NOM_DE_PASSE.matcher(nom).find() ? MOT_DE_PASSE : NOM_DE_SECRET.matcher(nom).find() ? SECRET
                : NOM_DE_PASSE.matcher(chemin).find() || NOM_DE_SECRET.matcher(chemin).find() || NOM_DOUTEUX.matcher(chemin).find() ? DOUTEUX : RIEN;
    }

    /** Vrai si la valeur rangée à ce chemin ({@code mysql.password}), ou cet élément de sa liste, ne doit pas être montrée. */
    public static boolean secret(String chemin, String valeur) {
        String v = valeur.strip();
        if (v.length() < 2 || v.equalsIgnoreCase("true") || v.equalsIgnoreCase("false") || v.equals("null")) {
            return false;
        }
        if (v.chars().anyMatch(Character::isWhitespace)) {
            // une phrase de passe, ou plusieurs lignes ; ailleurs, un texte où le mot est cité
            return PASSE.matcher(chemin).find();
        }
        boolean nombre = v.chars().allMatch(c -> Character.isDigit(c) || c == '.' || c == '-');
        return switch (soupcon(chemin)) {
            case MOT_DE_PASSE -> true;
            case SECRET -> !nombre && v.length() >= 4 && !v.startsWith("%");
            case DOUTEUX -> HASARD.matcher(v).matches();
            default -> false;
        };
    }

    /** La valeur d'un réglage, prête à être montrée. */
    public static String valeur(String chemin, String valeur) {
        return secret(chemin, valeur) ? MASQUE : texte(valeur);
    }

    /** Un texte libre (commentaire, message), sans les secrets qui se reconnaissent à leur forme. */
    public static String texte(String t) {
        // trop court pour en porter un : c'est le cas de presque toutes les valeurs
        if (t.length() < 7) {
            return t;
        }
        String s = t.length() < 12 ? t : FORME.matcher(t).replaceAll(MASQUE);
        s = s.length() < 32 ? s : LONGUE.matcher(s).replaceAll("«…»");
        return s.indexOf('.') < 0 && s.indexOf(':') < 0 ? s : ADRESSE.matcher(s).replaceAll("«adresse»");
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
