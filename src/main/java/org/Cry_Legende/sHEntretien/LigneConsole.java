package org.Cry_Legende.sHEntretien;

/**
 * Une ligne de la console retenue par {@link EcouteConsole}.
 *
 * @param fil     nom du fil qui l'a écrite
 * @param niveau  WARN, ERROR ou FATAL
 * @param journal nom du journal : celui du plugin, « Minecraft », vide, ou une classe du serveur
 * @param erreur  l'exception écrite avec la ligne, null sans exception
 * @param moment  l'état du serveur quand la ligne s'est écrite
 */
record LigneConsole(String fil, String niveau, String journal, String message, Throwable erreur, Ecarts.Moment moment) {

    LigneConsole(String fil, String niveau, String journal, String message, Throwable erreur) {
        this(fil, niveau, journal, message, erreur, Ecarts.Moment.ORDINAIRE);
    }

    /** La même ligne, sans ses codes de couleur. */
    LigneConsole lisible() {
        String propre = message == null ? "" : Masque.lisible(message);
        return propre.equals(message) ? this : new LigneConsole(fil, niveau, journal, propre, erreur, moment);
    }

    /** La première ligne du message qui n'est pas vide. */
    String premiereLigne() {
        return premiereLigne(message);
    }

    static String premiereLigne(String texte) {
        return texte == null ? "" : texte.lines().filter(l -> !l.isBlank()).findFirst().orElse("");
    }

    /** La ligne telle que logs/latest.log la montre, puis « Exception: message » : ce que lisent les motifs de pannes.ignores. */
    String brute() {
        String ligne = "[" + fil + "/" + niveau + "]: " + (journal.isEmpty() ? "" : "[" + journal + "] ") + message;
        return erreur == null ? ligne : ligne + "\n" + erreur;
    }
}
