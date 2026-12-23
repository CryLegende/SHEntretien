package org.Cry_Legende.sHEntretien;

/**
 * Une ligne de la console retenue par {@link EcouteConsole}.
 *
 * @param fil     nom du fil qui l'a écrite
 * @param niveau  WARN, ERROR ou FATAL
 * @param journal nom du journal : celui du plugin, « Minecraft », vide, ou une classe du serveur
 * @param erreur  l'exception écrite avec la ligne, null sans exception
 */
record LigneConsole(String fil, String niveau, String journal, String message, Throwable erreur) {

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
