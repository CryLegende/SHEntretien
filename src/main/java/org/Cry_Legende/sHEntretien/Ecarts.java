package org.Cry_Legende.sHEntretien;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Ce qui fait qu'une ligne de console ne vaut pas une carte Discord : elle est provoquée par une commande de l'équipe, par
 * l'arrêt du serveur ou par un rechargement, ou un service extérieur n'a pas répondu une fois. La ligne n'est pas perdue : pannes.yml la garde avec sa raison, et la même
 * erreur arrivée en dehors de ces moments part comme une erreur nouvelle.
 */
final class Ecarts {

    static final String COMMANDE = "commande";
    static final String ARRET = "arret";
    static final String RECHARGEMENT = "rechargement";
    static final String CONNU = "connu";
    /** Un service extérieur n'a pas répondu : sans carte tant que l'erreur ne revient pas ({@link Pannes#noter}). */
    static final String PASSAGERE = "passagere";

    private static final String CONSOLE = "net.minecraft.server.dedicated.DedicatedServer";
    private static final String JOUEUR = "net.minecraft.server.network.ServerGamePacketListenerImpl";

    private Ecarts() {
    }

    /**
     * L'état du serveur au moment où une ligne s'écrit.
     *
     * @param commande     écrite pendant une commande tapée à la console ou par un membre de l'équipe
     * @param arret        le serveur s'arrête
     * @param rechargement un plugin vient d'être désactivé en cours de jeu
     */
    record Moment(boolean commande, boolean arret, boolean rechargement) {
        static final Moment ORDINAIRE = new Moment(false, false, false);
    }

    /**
     * Vrai si cette pile passe par l'exécution d'une commande tapée : à la console (ou RCON), ou par un joueur de l'équipe.
     * Une commande lancée par un plugin (récompense, tâche planifiée, menu) ne passe par aucune des deux : elle reste signalée.
     *
     * @param equipe la dernière commande tapée sur ce fil l'a été par un membre de l'équipe
     */
    static boolean tapee(StackTraceElement[] pile, boolean equipe) {
        for (StackTraceElement cadre : pile) {
            String methode = cadre.getMethodName();
            if (cadre.getClassName().equals(CONSOLE) && (methode.contains("handleConsoleInputs") || methode.contains("runCommand"))) {
                return true;
            }
            if (equipe && cadre.getClassName().equals(JOUEUR) && methode.contains("ChatCommand")) {
                return true;
            }
        }
        return false;
    }

    /** Pourquoi cette ligne reste sans carte, « » pour une ligne à signaler. */
    static String raison(LigneConsole l, ReglagesPannes r) {
        Ecarts.Moment m = l.moment();
        if (!m.commande() && !m.arret() && !m.rechargement() && r.lignesEcartees().isEmpty() && r.passageres().isEmpty()) {
            return "";
        }
        String texte = texte(l);
        if (trouve(r.toujoursDire(), texte)) {
            return "";
        }
        if (m.commande() && r.ecarterCommandes()) {
            return COMMANDE;
        }
        if (trouve(r.lignesEcartees(), texte)) {
            return CONNU;
        }
        if ((m.arret() || m.rechargement()) && trouve(r.coupures(), texte)) {
            return m.arret() ? ARRET : RECHARGEMENT;
        }
        if (trouve(r.passageres(), texte)) {
            return PASSAGERE;
        }
        return "";
    }

    /** La ligne comme le journal l'écrit, puis toutes les causes de son exception : la vraie est souvent au fond. */
    private static String texte(LigneConsole l) {
        StringBuilder texte = new StringBuilder(l.brute());
        Throwable t = l.erreur() == null ? null : l.erreur().getCause();
        for (int i = 0; t != null && i < 16; t = t.getCause(), i++) {
            texte.append('\n').append(t);
        }
        return LecteurPannes.couper(texte.toString(), EcouteConsole.LIGNE_MAX * 2);
    }

    private static boolean trouve(List<Pattern> motifs, String texte) {
        for (Pattern motif : motifs) {
            if (motif.matcher(texte).find()) {
                return true;
            }
        }
        return false;
    }
}
