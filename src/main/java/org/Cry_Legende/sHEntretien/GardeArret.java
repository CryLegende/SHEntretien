package org.Cry_Legende.sHEntretien;

import org.bukkit.Server;

import java.util.logging.Logger;

/**
 * Garde d'arrêt : un fil qui regarde si le serveur s'arrête et coupe la JVM si l'arrêt dure plus longtemps que prévu. Un
 * plugin bloqué pendant l'arrêt (SuperiorSkyblock2 qui attend ses tâches de chunks, déjà vu sur Opale) laisserait sinon le
 * serveur hors ligne jusqu'à une intervention ; le script de lancement du serveur le relance dès que la JVM sort.
 * <p>
 * Le fil ne dépend pas de l'ordre où les plugins sont désactivés : il voit l'arrêt commencer, même quand un plugin désactivé
 * avant SHEntretien reste bloqué.
 */
final class GardeArret {

    private final Thread fil;

    GardeArret(Server serveur, Logger journal, int secondes) {
        this.fil = new Thread(() -> {
            try {
                while (!serveur.isStopping()) {
                    Thread.sleep(2000);
                }
                journal.info("Arrêt du serveur commencé : la JVM est coupée s'il dure plus de " + secondes + " s.");
                Thread.sleep(secondes * 1000L);
                String texte = "L'arrêt du serveur dure depuis " + secondes + " s : la JVM est coupée, le script de lancement relance le serveur.";
                journal.severe(texte);
                System.err.println("[SHEntretien] " + texte);
                Runtime.getRuntime().halt(1);
            } catch (InterruptedException e) {
                // SHEntretien désactivé hors d'un arrêt (rechargement) : la garde s'arrête avec lui
                Thread.currentThread().interrupt();
            }
        }, "SHEntretien garde d'arrêt");
        this.fil.setDaemon(true);
    }

    void demarrer() {
        this.fil.start();
    }

    void arreter() {
        this.fil.interrupt();
    }
}
