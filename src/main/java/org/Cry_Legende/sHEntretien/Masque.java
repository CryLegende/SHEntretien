package org.Cry_Legende.sHEntretien;

import java.util.regex.Pattern;

/**
 * Retire d'une ligne de console ce qui ne doit jamais sortir du serveur : adresses IP, mots de passe, jetons, adresses
 * complètes (chemin et paramètres), adresses mail, et ce qu'un joueur a tapé derrière une commande.
 */
final class Masque {

    private record Regle(Pattern motif, String par) {
        Regle(String motif, String par) {
            this(Pattern.compile(motif, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE), par);
        }
    }

    static final String UUID = "[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}";
    private static final String HEX = "[0-9a-f]{1,4}";

    /**
     * Toute commande, où qu'elle soit dans la ligne : une liste de noms aurait toujours un alias de retard. Un chemin de fichier et une
     * balise fermante n'en sont pas.
     */
    private static final Regle COMMANDE = new Regle("((?:(?<![\\w/<])/|(?<![\\w/:])//)\\p{L}[^\\s/'\"]*) (?!…).*", "$1 …");
    /** Celles où l'on tape un mot de passe. */
    private static final Regle MOT_DE_PASSE = new Regle("(?<![\\w/])(/(?:[\\w-]+:)?(?:login|l|log|register|reg|changepassword|changepass|changepw|chpwd|cp|"
            + "unregister|unreg|email|totp|2fa)) (?!…).*", "$1 …");

    /** Dans l'ordre : une adresse perd son chemin avant qu'on cherche les jetons, un nom d'hôte en chiffres devient ensuite « <ip> ». */
    private static final Regle[] REGLES = {
            // « Unhandled exception executing 'login motdepasse' in … » : seul le nom de la commande reste
            new Regle("(executing (?:tab-completer for |command )?'/?[^\\s']+) .*(?=' in )", "$1 …"),
            new Regle("(command exception: /\\S+) .*", "$1 …"),
            new Regle("('/[^\\s']+) .*(?=' threw an exception)", "$1 …"),
            new Regle("(command mismatch between server and client \\('/?[^\\s']+) .*(?='\\): got )", "$1 …"),
            // un paquet que le serveur recopie quand il échoue : la commande, le message, le panneau ou le champ de dialogue du joueur
            new Regle("\\b(Serverbound\\w+)\\[.*", "$1[…]"),
            COMMANDE,
            // adresse : le protocole et l'hôte, sans identifiants, chemin ni paramètres
            new Regle("\\b([a-z][a-z0-9+.-]*(?::[a-z][a-z0-9+.-]*)*://)(?:[^\\s/@\"'<>]*@)?([^\\s/?#;\"'<>()]+)[/?#;][^\\s\"'<>)]*", "$1$2/…"),
            new Regle("\\b([a-z][a-z0-9+.-]*(?::[a-z][a-z0-9+.-]*)*://)[^\\s/@\"'<>]*@", "$1"),
            new Regle("\\b(bearer|basic|bot)\\s+[\\w.~+/=-]{8,}", "$1 ***"),
            // « password=… », « "token": "…" », « mot de passe : … »
            new Regle("([\\w.-]*(?:passw(?:or)?d|passphrase|pwd|mdp|mot[ _-]?de[ _-]?passe|secret|token(?!s)|jeton(?!s)|api[ _-]?key|cl[ée][ _-]?api|credential|authorization)[\\w-]*[\"']?(?:\\s*[=:]\\s*|\\s+(?=[\"'])))"
                    + "(?:\"[^\"]*\"|'[^']*'|[^\\s,;)}\\]]+)", "$1***"),
            new Regle("[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+", "<mail>"),
            new Regle("(?<![\\d.])(?:\\d{1,3}\\.){3}\\d{1,3}(?!\\.?\\d)(?::\\d{1,5})?", "<ip>"),
            new Regle("(?<![\\w:.])\\[?(?:(?:" + HEX + ":){7}" + HEX + "|(?:" + HEX + "(?::" + HEX + "){0,6})?::(?:" + HEX + "(?::" + HEX + "){0,6})?)(?:%\\w+)?(?:]:\\d{1,5}|])?(?![\\w:])", "<ip>"),
            // suite longue où lettres et chiffres alternent : jeton, clé, texture ; un UUID et un nom de fichier n'en sont pas
            new Regle("(?<![\\w-])(?!" + UUID + "(?![\\w-]))(?=(?:[\\w-]*?\\d[\\w-]*?[a-z]){3})[\\w-]{28,}={0,2}(?:\\.[\\w-]+)*", "***"),
            new Regle("(?<![\\w-])(?=(?:[\\w.-]*?\\d[\\w.-]*?[a-z]){3})[\\w-]{18,}\\.[\\w-]{4,}\\.[\\w-]{18,}", "***"),
    };

    /** Couleurs de la console (séquences ANSI) et du jeu (« § »), puis tout ce qui ne s'imprime pas. */
    private static final Pattern COULEURS = Pattern.compile("\\x1B(?:\\[[0-9;:?]*[ -/]*[@-~]|][^\\x07\\x1B]*(?:\\x07|\\x1B\\\\)?|.)?|§[0-9a-fk-orxA-FK-ORX]");
    private static final Pattern INVISIBLES = Pattern.compile("[\\p{Cc}\\p{Cs}\\uFFFE\\uFFFF&&[^\\t\\n\\r]]");

    private Masque() {
    }

    /**
     * Le texte comme logs/latest.log le montre : un plugin qui écrit en couleur met des codes dans sa ligne. Avec eux, la
     * mémoire (pannes.yml) la rangerait en données binaires, et elle ne serait plus lisible au démarrage suivant.
     */
    static String lisible(String texte) {
        for (int i = 0; i < texte.length(); i++) {
            char c = texte.charAt(i);
            if (c < ' ' && c != '\t' && c != '\n' && c != '\r' || c == '§' || c >= 0x7F && c < 0xA0 || Character.isSurrogate(c) || c >= 0xFFFE) {
                return INVISIBLES.matcher(COULEURS.matcher(texte).replaceAll("")).replaceAll("");
            }
        }
        return texte;
    }

    /** Un texte du serveur, d'une exception ou d'un plugin d'ailleurs : il peut recopier n'importe quelle commande d'un joueur. */
    static String masquer(String texte) {
        return masquer(texte, false);
    }

    /**
     * @param deNous une phrase d'un de nos plugins : ce qu'elle dit après une commande est la raison ou la marche à suivre
     *               (« puis /shtab reload) : config.yml, ligne 12… »), pas ce qu'un joueur a tapé. Les mots de passe restent retirés
     */
    static String masquer(String texte, boolean deNous) {
        String propre = texte;
        for (Regle suivante : REGLES) {
            Regle regle = deNous && suivante == COMMANDE ? MOT_DE_PASSE : suivante;
            propre = regle.motif().matcher(propre).replaceAll(regle.par());
        }
        return propre;
    }
}
