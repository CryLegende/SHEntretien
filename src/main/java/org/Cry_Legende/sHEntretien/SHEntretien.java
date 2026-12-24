package org.Cry_Legende.sHEntretien;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.Cry_Legende.socle.FichierConfig;
import org.Cry_Legende.socle.Socle;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Entretien du serveur fait par le serveur lui-même : la garde d'arrêt (coupe la JVM d'un arrêt bloqué), la purge
 * du journal de la banque des îles à chaque démarrage avant que SuperiorSkyblock2 n'ouvre sa base, la lecture
 * des jars qui dit quels plugins demandent une mise à jour pour la version de Minecraft visée, l'alerte panne
 * (une erreur nouvelle dans la console prévient le staff) et la copie locale des têtes de HeadDatabase.
 */
public final class SHEntretien extends JavaPlugin implements TabExecutor {

    private static final List<String> SOUS_COMMANDES = List.of("statut", "versions", "compat", "pannes", "reload");

    // lus aussi par les lectures en arrière-plan et le fil de l'alerte
    private volatile YamlConfiguration config;
    private volatile YamlConfiguration messages;
    private GardeArret garde;
    /** L'alerte panne ; null quand elle est éteinte. */
    private volatile AlertePannes alerte;
    private final CommandePannes commandePannes = new CommandePannes(this);
    /** Ce que la purge a fait à ce démarrage, pour /shentretien statut. */
    private String bilanPurge = "pas encore faite";
    /** Le dernier bilan des versions des plugins, refait à chaque démarrage ; null avant la première lecture. */
    private volatile Versions.Rapport rapportVersions;
    /** Vrai pendant une lecture, pour ne pas en lancer deux à la fois. */
    private final java.util.concurrent.atomic.AtomicBoolean lectureEnCours = new java.util.concurrent.atomic.AtomicBoolean();
    private final java.util.concurrent.atomic.AtomicBoolean compatEnCours = new java.util.concurrent.atomic.AtomicBoolean();
    private RelaisReglages relais;

    @Override
    public void onLoad() {
        try {
            this.config = FichierConfig.charger(this, "config.yml");
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().severe("config.yml illisible, valeurs du jar utilisées : " + e.getMessage());
            this.config = valeursDuJar("config.yml");
        }
        ReglagesPannes pannes = ReglagesPannes.lire(this.config, getLogger()::warning);
        if (pannes.active()) {
            this.alerte = new AlertePannes(this, pannes);
            this.alerte.commencer();
        }
        this.bilanPurge = purgerBanque();
        getLogger().info("Journal de la banque des îles : " + this.bilanPurge);
    }

    @Override
    public void onEnable() {
        Socle.demarrer(this);
        try {
            this.messages = FichierConfig.charger(this, "messages.yml");
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().severe("messages.yml illisible, textes du jar utilisés : " + e.getMessage());
            this.messages = valeursDuJar("messages.yml");
        }
        demarrerGarde();
        brancherAlerte();
        dernierArret();
        PluginCommand commande = getCommand("shentretien");
        if (commande != null) {
            commande.setExecutor(this);
            commande.setTabCompleter(this);
        }
        programmerLectureVersions();
        programmerCompat();
        programmerCopieTetes();
        this.relais = new RelaisReglages(this);
        this.relais.poser();
        getServer().getPluginManager().registerEvents(this.relais, this);
    }

    // ------------------------------------------------------------------ compatibilité avec la version du jeu

    /** Refait tout seul quand la version du serveur ou un jar a changé depuis la dernière fois : rien à penser après une mise à jour. */
    private void programmerCompat() {
        if (!this.config.getBoolean("compat.active", true)) {
            return;
        }
        long secondes = Math.max(1L, this.config.getLong("versions.attendre-secondes", 10L)) + 5L;
        getServer().getScheduler().runTaskLaterAsynchronously(this, () -> {
            Path trace = getDataFolder().toPath().resolve("compat.txt");
            String empreinte = empreinte();
            try {
                if (java.nio.file.Files.exists(trace) && java.nio.file.Files.readString(trace).equals(empreinte)) {
                    return;
                }
                if (verifierCompat(null)) {
                    java.nio.file.Files.writeString(trace, empreinte);
                }
            } catch (IOException e) {
                getLogger().warning("compat.txt : " + e.getMessage());
            }
        }, secondes * 20L);
    }

    /** La version du serveur et chaque jar de plugin (nom, taille, date). */
    private String empreinte() {
        StringBuilder s = new StringBuilder(getServer().getVersion());
        for (Path jar : jars()) {
            s.append('\n').append(jar.getFileName()).append(' ').append(jar.toFile().length()).append(' ').append(jar.toFile().lastModified());
        }
        return s.toString();
    }

    private List<Path> jars() {
        try (java.util.stream.Stream<Path> s = java.nio.file.Files.list(getDataFolder().toPath().toAbsolutePath().getParent())) {
            return s.filter(p -> p.toString().endsWith(".jar")).sorted().toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    /**
     * À appeler hors des fils du jeu : lit le code de nos plugins (quelques secondes).
     *
     * @return faux quand la lecture n'a pas eu lieu : elle reste à faire
     */
    private boolean verifierCompat(CommandSender destinataire) {
        if (!this.compatEnCours.compareAndSet(false, true)) {
            if (destinataire != null) {
                envoyer(destinataire, "versions.en-cours", Map.of());
            }
            return false;
        }
        try {
            List<String> debuts = this.config.getStringList("compat.plugins");
            List<Compat.Cible> cibles = new ArrayList<>();
            Map<String, Plugin> parNom = new java.util.HashMap<>();
            for (Plugin plugin : getServer().getPluginManager().getPlugins()) {
                if (debuts.stream().noneMatch(plugin.getName()::startsWith)) {
                    continue;
                }
                Path jar = Path.of(plugin.getClass().getProtectionDomain().getCodeSource().getLocation().toURI());
                parNom.put(plugin.getName(), plugin);
                cibles.add(new Compat.Cible(plugin.getName(), plugin.getPluginMeta().getVersion(), jar,
                        Compat.paquetDe(plugin.getPluginMeta().getMainClass())));
            }
            ClassLoader serveur = getServer().getClass().getClassLoader();
            Compat.Rapport r = Compat.analyser(getServer().getMinecraftVersion(), cibles, jars(),
                    chemin -> {
                        java.io.InputStream in = serveur.getResourceAsStream(chemin);
                        return in == null ? ClassLoader.getSystemResourceAsStream(chemin) : in;
                    },
                    (nom, chemin, octets) -> reecrire(parNom.get(nom), chemin, octets));
            getLogger().info("Compatibilité avec Minecraft " + r.jeu() + " : " + r.plugins() + " plugins lus en " + r.millis() + " ms, "
                    + r.absents().size() + " appel(s) sans réponse, " + r.bientot().size() + " qui disparaîtra(ont) bientôt"
                    + (r.illisibles().isEmpty() ? "" : ", jars illisibles : " + String.join(", ", r.illisibles())));
            int max = Math.max(1, this.config.getInt("compat.lignes-max", 15));
            r.absents().stream().limit(max).forEach(m -> getLogger().warning(m.plugin() + " " + m.version() + " appelle " + m.quoi() + ", qui n'existe plus en "
                    + r.jeu() + " (" + m.ou() + ") : cette partie du plugin plantera, il faut le mettre à jour"));
            r.bientot().stream().limit(max).forEach(m -> getLogger().info("  à prévoir : " + m.plugin() + " utilise " + m.quoi() + ", annoncé comme retiré (" + m.ou() + ")"));
            if (destinataire != null) {
                envoyerCompat(destinataire, r, max);
            }
            return true;
        } catch (IOException | java.net.URISyntaxException | RuntimeException | LinkageError e) {
            getLogger().log(java.util.logging.Level.WARNING, "Compatibilité : lecture impossible", e);
            if (destinataire != null) {
                envoyer(destinataire, "compat.erreur", Map.of(), Map.of("erreur", String.valueOf(e.getMessage())));
            }
            return false;
        } finally {
            this.compatEnCours.set(false);
        }
    }

    /** Les octets tels que le serveur les charge : il remet lui-même à jour certains anciens noms. */
    @SuppressWarnings("deprecation")
    private byte[] reecrire(Plugin plugin, String chemin, byte[] octets) {
        try {
            return plugin instanceof org.bukkit.plugin.java.JavaPlugin java ? getServer().getUnsafe().processClass(java.getDescription(), chemin, octets) : octets;
        } catch (RuntimeException | LinkageError e) {
            return octets;
        }
    }

    private void envoyerCompat(CommandSender destinataire, Compat.Rapport r, int max) {
        Map<String, String> communes = Map.of("jeu", r.jeu(), "plugins", String.valueOf(r.plugins()), "millis", String.valueOf(r.millis()),
                "nombre", String.valueOf(r.absents().size()), "bientot", String.valueOf(r.bientot().size()));
        envoyer(destinataire, r.absents().isEmpty() ? "compat.rien" : "compat.resume", communes);
        for (int genre = 0; genre < 2; genre++) {
            List<Compat.Manque> liste = genre == 0 ? r.absents() : r.bientot();
            for (Compat.Manque m : liste.subList(0, Math.min(max, liste.size()))) {
                envoyer(destinataire, genre == 0 ? "compat.ligne" : "compat.ligne-bientot", Map.of("jeu", r.jeu(), "plugin", m.plugin(), "version", m.version()),
                        Map.of("quoi", m.quoi(), "ou", m.ou()));
            }
            if (liste.size() > max) {
                envoyer(destinataire, "compat.suite", Map.of("nombre", String.valueOf(liste.size() - max)));
            }
        }
    }

    /** Une fois par démarrage, quand HeadDatabase a fini de charger ses têtes. Sans lui, il n'y a rien à copier. */
    private void programmerCopieTetes() {
        if (!this.config.getBoolean("tetes.copie-locale", true)) {
            return;
        }
        long secondes = Math.max(60L, this.config.getLong("tetes.attendre-secondes", 300L));
        getServer().getScheduler().runTaskLaterAsynchronously(this, () -> {
            Plugin tetes = getServer().getPluginManager().getPlugin("HeadDatabase");
            if (tetes == null || !tetes.isEnabled()) {
                return;
            }
            try {
                getLogger().info("Copie locale des têtes de HeadDatabase : " + CopieTetes.ecrire(tetes) + ".");
            } catch (IOException | ReflectiveOperationException | RuntimeException | LinkageError e) {
                getLogger().warning("Copie locale des têtes de HeadDatabase impossible : " + e);
            }
        }, secondes * 20L);
    }

    /**
     * La lecture des jars part une fois, un moment après que le serveur tourne : tous les plugins sont alors
     * activés. Pareil après un chargement à chaud, qui ne donne aucun événement de démarrage.
     */
    private void programmerLectureVersions() {
        if (!this.config.getBoolean("versions.active", true)) {
            return;
        }
        long secondes = Math.max(1L, this.config.getLong("versions.attendre-secondes", 10L));
        // Compté en ticks, hors du fil principal : les ticks ne passent qu'une fois le serveur démarré, donc après
        // l'activation du dernier plugin, si long que soit le démarrage (en secondes réelles, la lecture tombait au
        // milieu de celui d'Opale et les derniers plugins passaient pour « non activés »).
        getServer().getScheduler().runTaskLaterAsynchronously(this, () -> lireVersionsAuDemarrage(secondes), secondes * 20L);
    }

    /**
     * La lecture du démarrage. Quand une lecture demandée par quelqu'un tombe au même moment, celle-ci repasse
     * une fois plus tard : le bilan du démarrage ne doit pas être perdu pour une seconde de malchance.
     */
    private void lireVersionsAuDemarrage(long secondes) {
        if (this.lectureEnCours.get()) {
            getServer().getAsyncScheduler().runDelayed(this, tache -> lireVersions(null, null),
                    secondes, java.util.concurrent.TimeUnit.SECONDS);
            return;
        }
        lireVersions(null, null);
    }

    /** Les pseudos à reconnaître dans les erreurs, et le premier tick : les messages partent une fois le serveur démarré. */
    private void brancherAlerte() {
        AlertePannes a = this.alerte;
        if (a != null) {
            getServer().getPluginManager().registerEvents(a, this);
            getServer().getScheduler().runTask(this, a::demarre);
        }
    }

    /** Après un rechargement : l'alerte prend les nouveaux réglages, s'allume ou s'éteint. */
    private void reglerAlerte() {
        ReglagesPannes nouveaux = ReglagesPannes.lire(this.config, getLogger()::warning);
        AlertePannes a = this.alerte;
        if (a != null && nouveaux.active()) {
            a.regler(nouveaux);
        } else if (a != null) {
            this.alerte = null;
            HandlerList.unregisterAll(a);
            a.arreter();
        } else if (nouveaux.active()) {
            this.alerte = new AlertePannes(this, nouveaux);
            this.alerte.commencer();
            brancherAlerte();
        }
    }

    AlertePannes alerte() {
        return this.alerte;
    }

    @Override
    public void onDisable() {
        if (this.relais != null) {
            this.relais.retirer();
        }
        if (this.alerte != null) {
            this.alerte.arreter();
            this.alerte = null;
        }
        // pendant un arrêt du serveur, la garde reste : c'est justement là qu'elle sert
        if (this.garde != null && !getServer().isStopping()) {
            this.garde.arreter();
        }
    }

    private String purgerBanque() {
        if (!this.config.getBoolean("banque-iles.active", true)) {
            return "éteinte";
        }
        Plugin ssb = getServer().getPluginManager().getPlugin("SuperiorSkyblock2");
        if (ssb != null && ssb.isEnabled()) {
            return "pas faite : SuperiorSkyblock2 tourne déjà (elle se fait au prochain démarrage)";
        }
        Path base = getDataFolder().toPath().toAbsolutePath().getParent().resolve(this.config.getString("banque-iles.base", ""));
        try {
            PurgeBanque.Resultat resultat = PurgeBanque.purger(base, this.config.getInt("banque-iles.garder-heures", 24),
                    this.config.getInt("banque-iles.secondes-max", 15), System.currentTimeMillis());
            String bilan = resultat.lignes() + " dépôts automatiques effacés en " + resultat.millis() + " ms";
            return resultat.arret() == null ? bilan : bilan + ", arrêtée avant la fin (" + resultat.arret() + ")";
        } catch (SQLException e) {
            return "pas faite : " + e.getMessage();
        }
    }

    /** Un arrêt bloqué avant ce démarrage : la console le redit, l'alerte panne l'envoie au staff. */
    private void dernierArret() {
        Path fiche = getDataFolder().toPath().resolve(GardeArret.FICHIER);
        GardeArret.Rapport rapport = java.nio.file.Files.isRegularFile(fiche) ? GardeArret.lire(fiche) : null;
        if (rapport != null) {
            // en information : un avertissement serait lu par l'alerte panne comme une erreur de plus
            getLogger().info("Dernier arrêt bloqué plus de " + rapport.secondes() + " s, "
                    + (rapport.nom().isEmpty() ? "sans plugin en cause sur le fil principal" : "par " + rapport.nom())
                    + " (" + rapport.endroit() + "). Piles : plugins/SHEntretien/" + GardeArret.FICHIER);
            if (this.alerte == null) {
                GardeArret.ranger(fiche);
            }
        }
    }

    private void demarrerGarde() {
        if (this.garde != null) {
            this.garde.arreter();
            this.garde = null;
        }
        if (this.config.getBoolean("garde-arret.active", true)) {
            this.garde = new GardeArret(getServer(), getLogger(), Math.max(10, this.config.getInt("garde-arret.secondes", 300)),
                    this.config.getInt("garde-arret.secondes-sauvegarde", 1800), getDataFolder().toPath());
            this.garde.demarrer();
            // tous les plugins activés : leurs noms sont notés tant que le serveur répond
            GardeArret g = this.garde;
            getServer().getScheduler().runTask(this, () -> g.connaitre(AlertePannes.plugins()));
        }
    }

    /**
     * Lit les jars du dossier des plugins et dit lesquels demandent une mise à jour. À appeler hors du fil
     * principal : la méthode ouvre des fichiers.
     *
     * @param destinataire qui a demandé la lecture, ou null quand c'est celle du démarrage
     * @param versionVisee version de Minecraft demandée, ou null pour celle de la configuration ou du serveur
     */
    private void lireVersions(CommandSender destinataire, String versionVisee) {
        if (!this.lectureEnCours.compareAndSet(false, true)) {
            if (destinataire != null) {
                envoyer(destinataire, "versions.en-cours", Map.of());
            }
            return;
        }
        try {
            String demandee = versionVisee != null && !versionVisee.isBlank() ? versionVisee
                    : this.config.getString("versions.cible", "");
            if (demandee == null || demandee.isBlank()) {
                demandee = getServer().getMinecraftVersion();
            }
            VersionJeu cible = VersionJeu.depuisJeu(demandee);
            if (cible == null) {
                if (destinataire != null) {
                    envoyer(destinataire, "versions.cible-illisible", Map.of("cible", demandee));
                } else {
                    getLogger().warning("versions.cible n'est pas une version de Minecraft : " + demandee);
                }
                return;
            }
            List<String> actifs = new ArrayList<>();
            for (Plugin plugin : getServer().getPluginManager().getPlugins()) {
                if (plugin.isEnabled()) {
                    actifs.add(plugin.getName());
                }
            }
            Versions.Rapport rapport = Versions.analyser(
                    getDataFolder().toPath().toAbsolutePath().getParent(),
                    cible,
                    this.config.getStringList("versions.ignores"),
                    this.config.getStringList("versions.a-surveiller"),
                    this.config.getBoolean("versions.jars-imbriques", true),
                    Math.max(1L, this.config.getLong("versions.jar-imbrique-max-mo", 16L)) * 1024L * 1024L,
                    Math.max(0L, this.config.getLong("versions.secondes-max", 20L)) * 1000L,
                    actifs);
            this.rapportVersions = rapport;
            journaliserVersions(rapport);
            if (destinataire != null) {
                envoyerVersions(destinataire, rapport);
            }
            envoyerVersionsDiscord(rapport);
        } finally {
            this.lectureEnCours.set(false);
        }
    }

    /** Le bilan dans la console, pour qu'un démarrage après une mise à jour du serveur se lise d'un coup d'œil. */
    private void journaliserVersions(Versions.Rapport rapport) {
        getLogger().info("Versions des plugins : " + rapport.jars() + " jars lus pour Minecraft "
                + rapport.cible().ligne() + " en " + rapport.millis() + " ms, "
                + rapport.aVerifier().size() + " à vérifier"
                + (rapport.eteints().isEmpty() ? "" : ", " + rapport.eteints().size() + " non activé(s)"));
        int max = this.config.getInt("versions.lignes-max", 15);
        int montres = 0;
        for (Versions.Jar jar : rapport.aVerifier()) {
            if (max > 0 && montres++ >= max) {
                getLogger().info("  … et " + (rapport.aVerifier().size() - max) + " autre(s), /shentretien versions pour tout voir");
                break;
            }
            getLogger().info("  à vérifier : " + jar.nom() + " " + jar.version()
                    + (jar.surveille() && jar.modules().isEmpty() ? " (sous surveillance, fichier "
                        : " (modules " + jar.modulesEnTexte() + ", fichier ") + jar.fichier() + ")");
        }
        if (!rapport.eteints().isEmpty()) {
            getLogger().warning("  plugins installés mais non activés : " + String.join(", ", rapport.eteints()));
        }
        if (rapport.arret() != null) {
            getLogger().warning("  lecture arrêtée avant la fin : " + rapport.arret());
        }
    }

    /** Le bilan en jeu : une ligne par plugin, le détail au survol. */
    private void envoyerVersions(CommandSender destinataire, Versions.Rapport rapport) {
        Map<String, String> communes = new LinkedHashMap<>();
        communes.put("cible", rapport.cible().ligne());
        communes.put("jars", String.valueOf(rapport.jars()));
        communes.put("millis", String.valueOf(rapport.millis()));
        communes.put("nombre", String.valueOf(rapport.aVerifier().size()));
        communes.put("eteints", String.valueOf(rapport.eteints().size()));
        envoyer(destinataire, "versions.resume", communes);
        if (rapport.aVerifier().isEmpty()) {
            envoyer(destinataire, "versions.rien", communes);
        }
        int max = this.config.getInt("versions.lignes-max", 15);
        int montres = 0;
        for (Versions.Jar jar : rapport.aVerifier()) {
            if (max > 0 && montres++ >= max) {
                envoyer(destinataire, "versions.suite", Map.of("nombre", String.valueOf(rapport.aVerifier().size() - max)));
                break;
            }
            Map<String, String> variables = new LinkedHashMap<>(communes);
            variables.put("plugin", jar.nom());
            variables.put("version", jar.version());
            variables.put("fichier", jar.fichier());
            variables.put("modules", jar.modulesEnTexte());
            variables.put("dernier", String.valueOf(jar.dernierModule()));
            variables.put("api", jar.api().isEmpty() ? "-" : jar.api());
            envoyer(destinataire, jar.surveille() && jar.modules().isEmpty()
                    ? "versions.ligne-surveille" : "versions.ligne", variables);
        }
        if (!rapport.eteints().isEmpty()) {
            envoyer(destinataire, "versions.eteints", Map.of("liste", String.join(", ", rapport.eteints()),
                    "nombre", String.valueOf(rapport.eteints().size())));
        }
        if (rapport.arret() != null) {
            envoyer(destinataire, "versions.arret", Map.of("arret", rapport.arret()));
        }
    }

    /** Le même bilan sur le webhook du Discord du staff, quand une adresse est configurée. */
    private void envoyerVersionsDiscord(Versions.Rapport rapport) {
        String url = this.config.getString("versions.discord.webhook", "");
        if (!Discord.configure(url)) {
            return;
        }
        if (rapport.aVerifier().isEmpty() && rapport.eteints().isEmpty()
                && !this.config.getBoolean("versions.discord.toujours", false)) {
            return;
        }
        StringBuilder corps = new StringBuilder("**Versions des plugins** · Minecraft ")
                .append(rapport.cible().ligne()).append(" · ").append(rapport.jars()).append(" jars lus");
        for (Versions.Jar jar : rapport.aVerifier()) {
            corps.append("\n• `").append(jar.nom()).append(' ').append(jar.version()).append('`')
                    .append(jar.surveille() && jar.modules().isEmpty() ? " sous surveillance"
                            : " dernier module " + jar.dernierModule());
        }
        if (!rapport.eteints().isEmpty()) {
            corps.append("\n:warning: non activé(s) : ").append(String.join(", ", rapport.eteints()));
        }
        if (rapport.arret() != null) {
            corps.append("\n:warning: ").append(rapport.arret());
        }
        String contenu = corps.length() > 1900 ? corps.substring(0, 1900) + " …" : corps.toString();
        String erreur = Discord.envoyer(url, Discord.texte(this.config.getString("versions.discord.nom", "SkyHand"), contenu));
        if (erreur != null) {
            getLogger().warning("Bilan des versions pas envoyé à Discord : " + erreur);
        }
    }

    private YamlConfiguration valeursDuJar(String nom) {
        YamlConfiguration valeurs = new YamlConfiguration();
        try (var flux = getResource(nom)) {
            if (flux != null) {
                valeurs.loadFromString(new String(flux.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            }
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().severe(nom + " du jar illisible : " + e.getMessage());
        }
        return valeurs;
    }

    /** Un texte de messages.yml, rempli ; vide si la clé n'existe pas. Codes & laissés tels quels. */
    String texte(String cle, Map<String, String> variables) {
        String texte = this.messages == null || !this.messages.isString(cle) ? null : this.messages.getString(cle);
        return texte == null ? "" : remplacer(texte, variables);
    }

    void envoyer(CommandSender destinataire, String cle, Map<String, String> variables) {
        envoyer(destinataire, cle, variables, Map.of());
    }

    /**
     * Envoie un texte de messages.yml. La clé porte soit une ligne, soit une section {@code texte:} plus
     * {@code survol:} (les lignes montrées quand la souris passe dessus) et {@code clic:} (la commande lancée au clic).
     *
     * @param brutes valeurs venues d'ailleurs (lignes de console) : leurs « & » ne sont jamais des couleurs
     */
    void envoyer(CommandSender destinataire, String cle, Map<String, String> variables, Map<String, String> brutes) {
        if (this.messages == null) {
            return;
        }
        // getString rend le toString() d'une section au lieu de null : c'est isString qui dit la vérité
        String texte = this.messages.isString(cle) ? this.messages.getString(cle) : null;
        List<String> survol = List.of();
        String clic = null;
        if (texte == null) {
            ConfigurationSection section = this.messages.getConfigurationSection(cle);
            if (section == null) {
                return;
            }
            texte = section.isString("texte") ? section.getString("texte") : null;
            survol = section.getStringList("survol");
            clic = section.getString("clic");
        }
        if (texte == null || texte.isEmpty()) {
            return;
        }
        Component ligne = composant(texte, variables, brutes);
        if (!survol.isEmpty()) {
            List<Component> lignes = new ArrayList<>();
            for (String brute : survol) {
                lignes.add(composant(brute, variables, brutes));
            }
            ligne = ligne.hoverEvent(Component.join(JoinConfiguration.newlines(), lignes));
        }
        if (clic != null && !clic.isBlank()) {
            ligne = ligne.clickEvent(ClickEvent.runCommand(remplacer(clic, variables)));
        }
        destinataire.sendMessage(ligne);
    }

    private static Component composant(String texte, Map<String, String> variables, Map<String, String> brutes) {
        Component ligne = LegacyComponentSerializer.legacyAmpersand().deserialize(remplacer(texte, variables));
        for (Map.Entry<String, String> brute : brutes.entrySet()) {
            ligne = ligne.replaceText(TextReplacementConfig.builder().matchLiteral("{" + brute.getKey() + "}")
                    .replacement(Component.text(brute.getValue())).build());
        }
        return ligne;
    }

    private static String remplacer(String texte, Map<String, String> variables) {
        String sortie = texte;
        for (Map.Entry<String, String> variable : variables.entrySet()) {
            sortie = sortie.replace("{" + variable.getKey() + "}", variable.getValue());
        }
        return sortie;
    }

    @Override
    public boolean onCommand(CommandSender expediteur, Command commande, String alias, String[] args) {
        String sous = args.length == 0 ? "" : args[0].toLowerCase(java.util.Locale.ROOT);
        if (!SOUS_COMMANDES.contains(sous)) {
            List<String> permises = SOUS_COMMANDES.stream().filter(s -> expediteur.hasPermission("shentretien.admin." + s)).toList();
            envoyer(expediteur, permises.isEmpty() ? "permission" : "usage",
                    Map.of("liste", permises.size() == 1 ? permises.get(0) : "<" + String.join("|", permises) + ">"));
            return true;
        }
        if (!expediteur.hasPermission("shentretien.admin." + sous)) {
            envoyer(expediteur, "permission", Map.of());
            return true;
        }
        if (sous.equals("statut")) {
            if (this.garde != null) {
                envoyer(expediteur, "garde-active", Map.of("secondes", String.valueOf(Math.max(10, this.config.getInt("garde-arret.secondes", 300)))));
            } else {
                envoyer(expediteur, "garde-eteinte", Map.of());
            }
            envoyer(expediteur, "purge", Map.of("bilan", this.bilanPurge));
            Versions.Rapport rapport = this.rapportVersions;
            envoyer(expediteur, "versions.statut", rapport == null
                    ? Map.of("cible", "-", "nombre", "pas encore lue", "jars", "0")
                    : Map.of("cible", rapport.cible().ligne(), "nombre", String.valueOf(rapport.aVerifier().size()),
                            "jars", String.valueOf(rapport.jars())));
            AlertePannes a = this.alerte;
            envoyer(expediteur, a == null ? "pannes.eteinte" : "pannes.statut", a == null ? Map.of()
                    : Map.of("nombre", AvisDiscord.nombre(a.pannes().nombre()), "lues", AvisDiscord.nombre(a.lignesLues()),
                            "perdues", AvisDiscord.nombre(a.lignesPerdues())));
            return true;
        }
        if (sous.equals("pannes")) {
            this.commandePannes.lancer(expediteur, java.util.Arrays.copyOfRange(args, 1, args.length));
            return true;
        }
        if (sous.equals("compat")) {
            envoyer(expediteur, "compat.lecture", Map.of());
            getServer().getAsyncScheduler().runNow(this, tache -> verifierCompat(expediteur));
            return true;
        }
        if (sous.equals("versions")) {
            if (!this.config.getBoolean("versions.active", true)) {
                envoyer(expediteur, "versions.eteinte", Map.of());
                return true;
            }
            String demandee = args.length > 1 ? args[1] : null;
            // la lecture ouvre des fichiers : jamais sur le fil principal
            getServer().getAsyncScheduler().runNow(this, tache -> lireVersions(expediteur, demandee));
            return true;
        }
        String fichier = "config.yml";
        try {
            YamlConfiguration nouvelleConfig = FichierConfig.charger(this, "config.yml");
            fichier = "messages.yml";
            YamlConfiguration nouveauxMessages = FichierConfig.charger(this, "messages.yml");
            this.config = nouvelleConfig;
            this.messages = nouveauxMessages;
            demarrerGarde();
            reglerAlerte();
            envoyer(expediteur, "recharge", Map.of());
        } catch (IOException | InvalidConfigurationException e) {
            // {fichier} est déjà dans le texte : la cause dit la ligne et le problème sans le nommer une deuxième fois
            Throwable probleme = e.getCause() instanceof InvalidConfigurationException ? e.getCause() : e;
            envoyer(expediteur, "recharge-erreur", Map.of("fichier", fichier, "erreur", String.valueOf(probleme.getMessage())));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender expediteur, Command commande, String alias, String[] args) {
        List<String> propositions = new ArrayList<>();
        if (args.length == 1) {
            for (String sous : SOUS_COMMANDES) {
                if (sous.startsWith(args[0].toLowerCase(java.util.Locale.ROOT)) && expediteur.hasPermission("shentretien.admin." + sous)) {
                    propositions.add(sous);
                }
            }
        } else if (args.length > 1 && args[0].equalsIgnoreCase("pannes") && expediteur.hasPermission("shentretien.admin.pannes")) {
            propositions.addAll(this.commandePannes.completer(expediteur, java.util.Arrays.copyOfRange(args, 1, args.length)));
        } else if (args.length == 2 && args[0].equalsIgnoreCase("versions")
                && expediteur.hasPermission("shentretien.admin.versions")) {
            // la version qui tourne, puis la suivante : préparer une mise à jour avant d'y passer
            VersionJeu courante = VersionJeu.depuisJeu(getServer().getMinecraftVersion());
            if (courante != null) {
                for (String suggestion : List.of(courante.ligne(),
                        courante.majeure() + "." + (courante.mineure() + 1),
                        (courante.majeure() + 1) + ".1")) {
                    if (suggestion.startsWith(args[1])) {
                        propositions.add(suggestion);
                    }
                }
            }
        }
        return propositions;
    }
}
