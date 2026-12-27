package org.Cry_Legende.sHEntretien;

import io.papermc.paper.ServerBuildInfo;
import org.bukkit.Bukkit;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * Alerte panne : une erreur nouvelle dans la console prévient le staff sur Discord, une seule fois. L'écoute
 * ({@link EcouteConsole}) ne fait que remplir une file ; tout le reste (reconnaître, compter, écrire la mémoire, envoyer) se
 * passe sur le fil de cette classe.
 */
final class AlertePannes implements Listener {

    private static final String FICHIER = "pannes.yml";
    /** Lignes en attente au plus : au-delà, elles sont seulement comptées. */
    private static final int FILE_MAX = 4096;
    private static final int PAR_PASSE = 1000;
    private static final long MINUTE = Duration.ofMinutes(1).toMillis();
    /** Un joueur parti depuis moins que ça a encore son nom remplacé dans les messages (sa sauvegarde, son départ). */
    private static final long PSEUDO_GARDE = Duration.ofMinutes(10).toMillis();

    private final SHEntretien plugin;
    private final Path fichier;
    private volatile ReglagesPannes reglages;
    private final BlockingQueue<LigneConsole> file = new ArrayBlockingQueue<>(FILE_MAX);
    /** Joueurs connectés (Long.MAX_VALUE), ou partis depuis peu (fin de leur sursis). */
    private final Map<String, Long> pseudos = new ConcurrentHashMap<>();
    private final LecteurPannes lecteur = new LecteurPannes(pseudos::containsKey, journal -> this.reglages.deNous(journal));
    private final Pannes pannes;
    private final EcouteConsole ecoute;
    private final Thread fil;
    private volatile boolean arret;
    /** La dernière commande tapée sur ce fil l'a été par un membre de l'équipe. */
    private final ThreadLocal<Boolean> equipe = ThreadLocal.withInitial(() -> Boolean.FALSE);
    /** Fin du moment qui suit la désactivation d'un plugin en cours de jeu. */
    private volatile long rechargementJusqua;

    // le reste ne sert qu'au fil de l'alerte
    private LecteurPannes.Plugins plugins = new LecteurPannes.Plugins(Map.of(), Map.of(), "");
    private long pluginsLus;
    private long derniereEcriture;
    private long dernierMenage;
    private boolean ecrireVite;
    private int echecs;
    /** L'arrêt bloqué du lancement précédent part avant ce moment plus tard ; Long.MAX_VALUE tant que le serveur démarre. */
    private long arretPas = Long.MAX_VALUE;
    private volatile long demarreA;
    private boolean erreurDite;

    AlertePannes(SHEntretien plugin, ReglagesPannes reglages) {
        this.plugin = plugin;
        this.reglages = reglages;
        this.fichier = plugin.getDataFolder().toPath().resolve(FICHIER);
        this.pannes = memoire(reglages);
        this.fil = new Thread(this::vivre, "SHEntretien alerte panne");
        this.fil.setDaemon(true);
        this.ecoute = new EcouteConsole(file, fil.threadId(), reglages.nosPlugins());
        this.ecoute.observer(this::moment);
    }

    /** Dès le chargement du plugin, avant l'activation des autres : leurs erreurs de démarrage comptent. */
    void commencer() {
        ecoute.poser();
        fil.start();
    }

    /** Premier tick : le serveur tourne, les messages pourront partir. */
    void demarre() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            pseudos.put(nu(p.getName()), Long.MAX_VALUE);
        }
        demarreA = System.currentTimeMillis();
        pannes.demarre(demarreA);
    }

    void regler(ReglagesPannes nouveaux) {
        reglages = nouveaux;
        pannes.regler(nouveaux);
        ecoute.surveiller(nouveaux.nosPlugins());
    }

    /** Retire l'écoute, laisse le fil finir la file et écrire la mémoire (3 secondes au plus). */
    void arreter() {
        ecoute.retirer();
        arret = true;
        fil.interrupt();
        try {
            fil.join(3000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    Pannes pannes() {
        return pannes;
    }

    ReglagesPannes reglages() {
        return reglages;
    }

    long lignesLues() {
        return ecoute.lues();
    }

    long lignesPerdues() {
        return ecoute.perdues();
    }

    // ------------------------------------------------------------------ moment d'une ligne

    /** Sur le fil qui écrit la ligne : sa pile et celle de l'exception disent si une commande tapée l'a provoquée. */
    private Ecarts.Moment moment(Throwable erreur) {
        boolean deLEquipe = equipe.get();
        boolean commande = Ecarts.tapee(Thread.currentThread().getStackTrace(), deLEquipe);
        Throwable t = erreur;
        for (int i = 0; !commande && t != null && i < 16; t = t.getCause(), i++) {
            commande = Ecarts.tapee(t.getStackTrace(), deLEquipe);
        }
        return new Ecarts.Moment(commande, Bukkit.getServer() != null && Bukkit.isStopping(),
                System.currentTimeMillis() < rechargementJusqua);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void commandeTapee(PlayerCommandPreprocessEvent e) {
        equipe.set(e.getPlayer().hasPermission("shentretien.equipe"));
    }

    @EventHandler
    public void desactivation(PluginDisableEvent e) {
        if (!Bukkit.isStopping()) {
            rechargementJusqua = System.currentTimeMillis() + reglages.rechargement();
        }
    }

    // ------------------------------------------------------------------ pseudos

    @EventHandler(priority = EventPriority.LOWEST)
    public void avantConnexion(AsyncPlayerPreLoginEvent e) {
        pseudos.putIfAbsent(nu(e.getName()), System.currentTimeMillis() + PSEUDO_GARDE);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void connexion(PlayerJoinEvent e) {
        pseudos.put(nu(e.getPlayer().getName()), Long.MAX_VALUE);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void depart(PlayerQuitEvent e) {
        pseudos.put(nu(e.getPlayer().getName()), System.currentTimeMillis() + PSEUDO_GARDE);
    }

    /** Le pseudo sans le signe que Floodgate met devant ceux de Bedrock. */
    private static String nu(String pseudo) {
        int debut = 0;
        while (debut < pseudo.length() - 1 && !Character.isLetterOrDigit(pseudo.charAt(debut)) && pseudo.charAt(debut) != '_') {
            debut++;
        }
        return pseudo.substring(debut);
    }

    // ------------------------------------------------------------------ fil de l'alerte

    private void vivre() {
        while (true) {
            LigneConsole ligne = null;
            try {
                ligne = file.poll(pannes.attend() || ecrireVite ? 1 : 10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                // arrêt demandé
            }
            boolean fin = arret;
            try {
                for (int n = 1; ligne != null; ligne = n++ < PAR_PASSE || fin ? file.poll() : null) {
                    traiter(ligne);
                }
                long maintenant = System.currentTimeMillis();
                if (!fin) {
                    dire(maintenant);
                    direArret(maintenant);
                    menage(maintenant);
                }
                if (fin || maintenant - derniereEcriture >= (ecrireVite ? 5_000 : MINUTE)) {
                    ecrire(maintenant);
                }
            } catch (RuntimeException | LinkageError | StackOverflowError e) {
                // la ligne en cause est sautée et l'alerte continue ; un motif de pannes.ignores trop gourmand déborde ici, par exemple
                // dit une seule fois : cette ligne n'est pas relue par l'alerte, mais une erreur en boucle remplirait la console
                if (!erreurDite) {
                    erreurDite = true;
                    plugin.getLogger().log(Level.SEVERE, "Alerte panne : erreur de l'alerte elle-même, les suivantes ne seront pas écrites", e);
                }
            }
            if (fin) {
                return;
            }
        }
    }

    private void traiter(LigneConsole ecrite) {
        LigneConsole ligne = ecrite.lisible();
        if (reglages.ignore(ligne)) {
            return;
        }
        long maintenant = System.currentTimeMillis();
        if (maintenant - pluginsLus > 1000) {
            plugins = plugins();
            pluginsLus = maintenant;
        }
        LecteurPannes.Lecture lecture = lecteur.lire(ligne, plugins);
        if (lecture != null && pannes.noter(lecture, maintenant, Ecarts.raison(ligne, reglages))) {
            ecrireVite = true;
        }
    }

    static LecteurPannes.Plugins plugins() {
        Map<String, LecteurPannes.Origine> parChargeur = new HashMap<>();
        Map<String, LecteurPannes.Origine> parJournal = new HashMap<>();
        for (Plugin p : Bukkit.getPluginManager().getPlugins()) {
            if (p == null) {
                continue;
            }
            LecteurPannes.Origine origine = new LecteurPannes.Origine(p.getName(), p.getPluginMeta().getVersion());
            String chargeur = p.getClass().getClassLoader().getName();
            if (chargeur != null) {
                parChargeur.put(chargeur, origine);
            }
            parJournal.put(p.getName(), origine);
            if (p.getPluginMeta().getLoggerPrefix() != null) {
                parJournal.putIfAbsent(p.getPluginMeta().getLoggerPrefix(), origine);
            }
        }
        return new LecteurPannes.Plugins(parChargeur, parJournal, versionServeur());
    }

    /** « 26.4-205-1a2b3c4 » : avec le numéro de construction, une panne du serveur corrigée puis revenue est dite de nouveau. */
    private static String versionServeur() {
        try {
            return ServerBuildInfo.buildInfo().asString(ServerBuildInfo.StringRepresentation.VERSION_SIMPLE);
        } catch (RuntimeException | LinkageError e) {
            return Bukkit.getMinecraftVersion();
        }
    }

    private void menage(long maintenant) {
        if (maintenant - dernierMenage < MINUTE) {
            return;
        }
        dernierMenage = maintenant;
        pseudos.values().removeIf(fin -> fin < maintenant);
        pannes.oublier(maintenant);
        ecoute.maintenir();
    }

    private void dire(long maintenant) {
        Pannes.Avis avis = pannes.aDire(maintenant);
        if (avis == null) {
            return;
        }
        if (!Discord.configure(reglages.webhook())) {
            if (avis.apprises() >= 0) {
                plugin.getLogger().info("Alerte panne : apprentissage fini, " + avis.apprises() + " erreur(s) connue(s).");
            }
            pannes.dit(avis, false, maintenant);
            return;
        }
        String erreur = Discord.envoyer(reglages.webhook(), message(avis));
        if (erreur == null) {
            pannes.dit(avis, true, System.currentTimeMillis());
            echecs = 0;
            return;
        }
        // l'attente double à chaque échec, jusqu'à une heure ; la console ne le dit qu'une fois
        if (echecs++ == 0 && !arret) {
            plugin.getLogger().warning("Alerte panne : message pas envoyé à Discord (" + erreur + "), nouvel essai plus tard.");
        }
        pannes.reporter(maintenant + Math.min(60, 1L << Math.min(echecs - 1, 6)) * MINUTE);
    }

    /** L'arrêt que la garde a dû couper avant ce démarrage : dit une fois, puis le fichier est mis de côté. */
    private void direArret(long maintenant) {
        if (demarreA == 0) {
            return;
        }
        if (arretPas == Long.MAX_VALUE) {
            arretPas = demarreA + reglages.apresDemarrage();
        }
        Path fiche = plugin.getDataFolder().toPath().resolve(GardeArret.FICHIER);
        if (maintenant < arretPas || !Files.isRegularFile(fiche)) {
            return;
        }
        GardeArret.Rapport rapport = GardeArret.lire(fiche);
        if (rapport != null && Discord.configure(reglages.webhook())) {
            String erreur = Discord.envoyer(reglages.webhook(), AvisDiscord.arret(rapport, reglages, serveur(), plugin::texte));
            if (erreur != null) {
                plugin.getLogger().info("Alerte d'arrêt bloqué pas envoyée à Discord (" + erreur + "), nouvel essai plus tard.");
                arretPas = maintenant + 5 * MINUTE;
                return;
            }
        }
        GardeArret.ranger(fiche);
        // dit une seule fois par démarrage, même si la fiche n'a pas pu être mise de côté
        arretPas = Long.MAX_VALUE - 1;
    }

    private String message(Pannes.Avis avis) {
        return AvisDiscord.ecrire(avis, reglages, serveur(), plugin::texte);
    }

    /**
     * Envoie un exemple au webhook. Hors du fil principal.
     *
     * @return null si Discord l'a pris, sinon ce qui a empêché l'envoi
     */
    String essayer() {
        Panne exemple = new Panne(0, "", 0);
        exemple.plugin = plugin.getName();
        exemple.version = plugin.getPluginMeta().getVersion();
        exemple.ligne = plugin.texte("pannes.discord.essai", Map.of());
        exemple.endroit = "AlertePannes.essayer (AlertePannes.java)";
        exemple.nombre = 1;
        return Discord.envoyer(reglages.webhook(), message(new Pannes.Avis(List.of(exemple), -1)));
    }

    /** Le nom du serveur dans les messages : pannes.discord.serveur, sinon celui de son dossier. */
    private String serveur() {
        if (!reglages.serveur().isBlank()) {
            return reglages.serveur();
        }
        String dossier = String.valueOf(Path.of("").toAbsolutePath().getFileName());
        return dossier.isEmpty() ? dossier : Character.toUpperCase(dossier.charAt(0)) + dossier.substring(1);
    }

    // ------------------------------------------------------------------ mémoire

    private Pannes memoire(ReglagesPannes reglages) {
        long maintenant = System.currentTimeMillis();
        if (Files.isRegularFile(fichier)) {
            try {
                return Pannes.lire(Files.readString(fichier, StandardCharsets.UTF_8), reglages, maintenant);
            } catch (IOException | InvalidConfigurationException e) {
                plugin.getLogger().warning(FICHIER + " illisible, l'alerte panne recommence son apprentissage : " + e.getMessage());
            }
        }
        return new Pannes(reglages, maintenant);
    }

    private void ecrire(long maintenant) {
        derniereEcriture = maintenant;
        ecrireVite = false;
        if (!pannes.aEcrire()) {
            return;
        }
        Path temporaire = fichier.resolveSibling(FICHIER + ".tmp");
        try {
            Files.createDirectories(fichier.getParent());
            Files.writeString(temporaire, pannes.ecrire(), StandardCharsets.UTF_8);
            Files.move(temporaire, fichier, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            pannes.ecritureRatee();
            plugin.getLogger().warning(FICHIER + " pas écrit : " + e.getMessage());
        }
    }
}
