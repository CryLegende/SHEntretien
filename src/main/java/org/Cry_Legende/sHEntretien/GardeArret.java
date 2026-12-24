package org.Cry_Legende.sHEntretien;

import org.bukkit.Server;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.logging.Logger;

/**
 * Garde d'arrêt : un fil qui regarde si le serveur s'arrête et coupe la JVM si l'arrêt dure plus longtemps que prévu. Un
 * plugin bloqué pendant l'arrêt (SuperiorSkyblock2 qui attend ses tâches de chunks, déjà vu sur Opale) laisserait sinon le
 * serveur hors ligne jusqu'à une intervention ; le script de lancement du serveur le relance dès que la JVM sort.
 * <p>
 * Avant de couper, il écrit la pile du fil principal et des fils des plugins, avec le plugin en cause, dans
 * {@value #FICHIER} : l'alerte part au démarrage suivant.
 * <p>
 * Le fil ne dépend pas de l'ordre où les plugins sont désactivés : il voit l'arrêt commencer, même quand un plugin désactivé
 * avant SHEntretien reste bloqué. Le serveur ne se dit en arrêt qu'au début de son arrêt : une sauvegarde ou un rechargement en
 * cours de jeu ne déclenche rien.
 * <p>
 * Un arrêt long n'est pas toujours un arrêt bloqué : tant que le serveur écrit encore sur le disque (mondes à enregistrer,
 * fichiers d'un plugin), la coupure attend, elle perdrait ce qui n'est pas encore écrit.
 */
final class GardeArret {

    static final String FIL = "SHEntretien garde d'arrêt";
    static final String FICHIER = "arret-bloque.yml";
    private static final String RANGE = "arret-bloque-dernier.yml";
    private static final String FIL_PRINCIPAL = "Server thread";
    private static final int LIGNES_PRINCIPAL = 80;
    private static final int LIGNES_AUTRE = 25;
    private static final int FILS_MAX = 20;
    /** Temps d'observation avant de couper. Le serveur attend jusqu'à 60 s les tâches d'un monde, puis 60 s ses fichiers, sans rien écrire. */
    private static final int OBSERVER_S = 130;
    /** Octets écrits pendant ce temps au-dessus desquels le serveur travaille encore : un serveur bloqué n'écrit que son journal. */
    static final long TRAVAILLE = 1L << 20;

    /**
     * Ce qu'un arrêt bloqué a laissé.
     *
     * @param nom     « SHGuide 2.5.0 » : le plugin en cause sur le fil principal, vide si aucun
     * @param endroit la ligne de code où ce fil attendait
     * @param autres  sans plugin sur le fil principal, ceux qui ont encore un fil
     */
    record Rapport(int secondes, String nom, String endroit, List<String> autres, List<String> piles) {
    }

    /** Le temps qui passe, remplacé dans les essais. */
    @FunctionalInterface
    interface Pause {
        void dormir(int secondes) throws InterruptedException;
    }

    private final Thread fil;
    private volatile LecteurPannes.Plugins plugins = new LecteurPannes.Plugins(Map.of(), Map.of(), "");

    /**
     * @param secondes    durée d'un arrêt à partir de laquelle un serveur qui n'écrit plus rien est coupé
     * @param secondesMax durée à partir de laquelle il l'est même s'il écrit encore
     */
    GardeArret(Server serveur, Logger journal, int secondes, int secondesMax, Path dossier) {
        this.fil = new Thread(() -> {
            try {
                while (!serveur.isStopping()) {
                    Thread.sleep(2000);
                }
                dire(journal, "Arrêt du serveur commencé : la JVM est coupée s'il est bloqué plus de " + secondes + " s.");
                int duree = attendre(secondes, secondesMax, GardeArret::ecrits, s -> Thread.sleep(s * 1000L), texte -> dire(journal, texte));
                couper(journal, duree, dossier);
            } catch (InterruptedException e) {
                // SHEntretien désactivé hors d'un arrêt (rechargement) : la garde s'arrête avec lui
                Thread.currentThread().interrupt();
            }
        }, FIL);
        this.fil.setDaemon(true);
    }

    /** Attend le moment de couper ; rend la durée de l'arrêt à ce moment. {@code ecrits} : octets écrits depuis le lancement, -1 si inconnu. */
    static int attendre(int secondes, int secondesMax, LongSupplier ecrits, Pause pause, Consumer<String> dire) throws InterruptedException {
        int pas = Math.min(OBSERVER_S, secondes);
        int duree = secondes - pas;
        pause.dormir(duree);
        while (true) {
            long avant = ecrits.getAsLong();
            pause.dormir(pas);
            duree += pas;
            long ecrit = avant < 0 ? 0 : ecrits.getAsLong() - avant;
            if (ecrit < TRAVAILLE || duree >= secondesMax) {
                return duree;
            }
            dire.accept("L'arrêt dure depuis " + duree + " s, mais le serveur enregistre encore ses données (" + (ecrit >> 20) + " Mo en " + pas
                    + " s) : la coupure attend, au plus jusqu'à " + secondesMax + " s.");
            pas = Math.min(OBSERVER_S, secondesMax - duree);
        }
    }

    /**
     * Octets que ce serveur a écrits sur le disque depuis son lancement, -1 quand le système ne le dit pas (hors de Linux). Le réseau
     * n'y est pas : un serveur bloqué répond encore au proxy, qui l'interroge chaque seconde.
     */
    static long ecrits() {
        try {
            for (String ligne : Files.readAllLines(Path.of("/proc/self/io"))) {
                if (ligne.startsWith("write_bytes:")) {
                    return Long.parseLong(ligne.substring("write_bytes:".length()).strip());
                }
            }
        } catch (IOException | RuntimeException e) {
            // rien à lire : la garde coupe à l'heure prévue
        }
        return -1;
    }

    /** Le journal est peut-être ce qui bloque l'arrêt : un autre fil écrit, la garde ne l'attend pas. */
    private static void dire(Logger journal, String texte) {
        Thread ligne = new Thread(() -> journal.info(texte), FIL);
        ligne.setDaemon(true);
        ligne.start();
    }

    /** Écrire les piles peut se bloquer à son tour (journal coincé) : un autre fil le fait, et la coupure l'attend 10 s au plus. */
    private void couper(Logger journal, int secondes, Path dossier) {
        try {
            Thread notes = new Thread(() -> noter(journal, secondes, dossier), FIL);
            notes.setDaemon(true);
            notes.start();
            notes.join(10_000L);
        } catch (Throwable t) {
            // la coupure se fait dans tous les cas
        } finally {
            Runtime.getRuntime().halt(1);
        }
    }

    private void noter(Logger journal, int secondes, Path dossier) {
        try {
            Rapport r = examiner(Thread.getAllStackTraces(), plugins, secondes);
            // le fichier d'abord, sans passer par le journal : un journal coincé ne doit rien faire perdre
            Files.createDirectories(dossier);
            Files.writeString(dossier.resolve(FICHIER), ecrire(r), StandardCharsets.UTF_8);
            String qui = r.nom().isEmpty() ? "aucun plugin sur le fil principal" : "bloqué par " + r.nom();
            journal.severe("Arrêt bloqué plus de " + secondes + " s, " + qui + " (" + r.endroit()
                    + "). La JVM est coupée, le script de lancement relance le serveur.");
            r.piles().forEach(System.err::println);
        } catch (Throwable t) {
            System.err.println("[SHEntretien] Piles de l'arrêt bloqué pas écrites : " + t);
        }
        System.err.println("[SHEntretien] L'arrêt du serveur dure depuis " + secondes + " s : la JVM est coupée.");
    }

    /** Lit les piles : le plugin en cause est celui dont le onDisable est sur le fil principal, sinon le premier de sa pile. */
    static Rapport examiner(Map<Thread, StackTraceElement[]> fils, LecteurPannes.Plugins plugins, int secondes) {
        List<String> piles = new ArrayList<>();
        String nom = "";
        String endroit = "";
        for (Map.Entry<Thread, StackTraceElement[]> f : fils.entrySet()) {
            if (!f.getKey().getName().equals(FIL_PRINCIPAL)) {
                continue;
            }
            StackTraceElement[] pile = f.getValue();
            StackTraceElement cause = null;
            for (StackTraceElement e : pile) {
                if (LecteurPannes.parChargeur(e, plugins) != null) {
                    if (cause == null) {
                        cause = e;
                    }
                    if (e.getMethodName().equals("onDisable")) {
                        LecteurPannes.Origine desactive = LecteurPannes.parChargeur(e, plugins);
                        // l'endroit reste la ligne la plus haute de ce plugin, là où il attend
                        for (StackTraceElement haut : pile) {
                            LecteurPannes.Origine o = LecteurPannes.parChargeur(haut, plugins);
                            if (o != null && o.plugin().equals(desactive.plugin())) {
                                cause = haut;
                                break;
                            }
                        }
                        break;
                    }
                }
            }
            if (cause != null) {
                LecteurPannes.Origine o = LecteurPannes.parChargeur(cause, plugins);
                nom = o.version().isEmpty() ? o.plugin() : o.plugin() + " " + o.version();
                endroit = endroit(cause);
            } else if (pile.length > 0) {
                endroit = endroit(pile[0]);
            }
            ajouter(piles, f.getKey(), pile, LIGNES_PRINCIPAL);
        }
        Set<String> autres = new LinkedHashSet<>();
        int gardes = 0;
        for (Map.Entry<Thread, StackTraceElement[]> f : fils.entrySet()) {
            String fil = f.getKey().getName();
            if (fil.equals(FIL_PRINCIPAL) || fil.equals(FIL) || fil.startsWith("SHEntretien ")) {
                continue;
            }
            boolean dePlugin = false;
            for (StackTraceElement e : f.getValue()) {
                LecteurPannes.Origine o = LecteurPannes.parChargeur(e, plugins);
                if (o != null) {
                    dePlugin = true;
                    autres.add(o.plugin());
                }
            }
            if (dePlugin && gardes++ < FILS_MAX) {
                ajouter(piles, f.getKey(), f.getValue(), LIGNES_AUTRE);
            }
        }
        return new Rapport(secondes, nom, endroit, nom.isEmpty() ? autres.stream().limit(10).toList() : List.of(), piles);
    }

    private static void ajouter(List<String> piles, Thread fil, StackTraceElement[] pile, int max) {
        piles.add("Fil « " + fil.getName() + " » (" + fil.getState() + ")");
        for (int i = 0; i < pile.length && i < max; i++) {
            piles.add("  at " + pile[i]);
        }
    }

    private static String endroit(StackTraceElement c) {
        return LecteurPannes.nomCourt(c.getClassName()) + "." + c.getMethodName()
                + (c.getFileName() == null ? "" : " (" + c.getFileName() + (c.getLineNumber() < 0 ? "" : ":" + c.getLineNumber()) + ")");
    }

    static String ecrire(Rapport r) {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of("Dernier arrêt coupé par la garde de SHEntretien : le plugin en cause et les piles."));
        y.set("date", java.time.LocalDateTime.now().withNano(0).toString());
        y.set("secondes", r.secondes());
        y.set("plugin", r.nom());
        y.set("endroit", r.endroit());
        y.set("autres", r.autres());
        y.set("piles", r.piles());
        return y.saveToString();
    }

    /** Null si le fichier ne se lit pas. */
    static Rapport lire(Path fiche) {
        try {
            YamlConfiguration y = new YamlConfiguration();
            y.loadFromString(Files.readString(fiche, StandardCharsets.UTF_8));
            return new Rapport(y.getInt("secondes"), y.getString("plugin", ""), y.getString("endroit", ""),
                    y.getStringList("autres"), y.getStringList("piles"));
        } catch (IOException | InvalidConfigurationException e) {
            return null;
        }
    }

    /** L'arrêt est dit : la fiche reste lisible sous un autre nom. */
    static void ranger(Path fiche) {
        try {
            Files.move(fiche, fiche.resolveSibling(RANGE), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            // elle sera redite au prochain démarrage
        }
    }

    void connaitre(LecteurPannes.Plugins connus) {
        this.plugins = connus;
    }

    void demarrer() {
        repeter();
        this.fil.start();
    }

    /**
     * Fait tout une fois à vide. Pendant un arrêt, SHEntretien est désactivé et son jar fermé, souvent avant le regard suivant du fil :
     * une classe dont la garde ne s'est pas encore servie ne se chargerait plus, et elle mourrait sans rien couper.
     */
    private void repeter() {
        try {
            attendre(0, 0, GardeArret::ecrits, s -> { }, texte -> { });
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        ecrire(examiner(Map.of(Thread.currentThread(), Thread.currentThread().getStackTrace()), plugins, 0));
    }

    void arreter() {
        this.fil.interrupt();
    }
}
