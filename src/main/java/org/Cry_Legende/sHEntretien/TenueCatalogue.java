package org.Cry_Legende.sHEntretien;

import org.Cry_Legende.sHEntretien.catalogue.Catalogue;
import org.Cry_Legende.sHEntretien.catalogue.Documentation;
import org.Cry_Legende.sHEntretien.catalogue.Dossier;
import org.Cry_Legende.sHEntretien.catalogue.Mots;
import org.Cry_Legende.sHEntretien.catalogue.Porte;
import org.Cry_Legende.sHEntretien.catalogue.Tri;
import org.Cry_Legende.socle.FichierConfig;
import org.bukkit.command.Command;
import org.bukkit.command.PluginIdentifiableCommand;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Tient le catalogue de ce serveur et son accès pour les IA : une première lecture un moment après le démarrage, puis un regard régulier sur
 * les plugins, leurs fichiers, la documentation et les commandes. Un plugin ajouté ou retiré se voit au regard suivant. Tout se passe sur
 * son propre fil ; le fil du jeu ne donne que la table des commandes.
 */
final class TenueCatalogue implements Listener {

    /** Millisecondes laissées au jeu entre deux fichiers de la première lecture. */
    private static final int REPOS = 6;

    private final SHEntretien plugin;
    private ScheduledExecutorService fil;
    private volatile Catalogue catalogue;
    private volatile Porte porte;
    /** Les réglages en service : un rechargement qui n'y change rien garde le catalogue tel qu'il est. */
    private String enService = "";
    private volatile boolean commandesARelire;
    // sur le fil du catalogue seulement
    private BaseDocumentation base;
    private long documentationRegardee;
    private String dernierProbleme = "";

    TenueCatalogue(SHEntretien plugin) {
        this.plugin = plugin;
    }

    /** Le catalogue, null s'il est éteint. Il peut ne pas être encore prêt. */
    Catalogue catalogue() {
        return catalogue;
    }

    /** L'accès des IA, null s'il est fermé. */
    Porte porte() {
        return porte;
    }

    // ------------------------------------------------------------------ réglages

    /** Au démarrage et à chaque rechargement, sur le fil du jeu. */
    void regler(YamlConfiguration c) {
        String voulus = valeurs(c, "catalogue") + valeurs(c, "acces-ia");
        if (voulus.equals(enService)) {
            return;
        }
        arreter();
        enService = voulus;
        if (!c.getBoolean("catalogue.active", false)) {
            return;
        }
        Path racine = plugin.getDataFolder().toPath().toAbsolutePath().getParent().getParent();
        Catalogue k = construire(c, racine);
        catalogue = k;
        base = BaseDocumentation.depuis(c.getConfigurationSection("catalogue.documentation"));
        documentationRegardee = 0;
        long entreDocumentations = TimeUnit.MINUTES.toMillis(Math.max(1, c.getLong("catalogue.documentation.relire-minutes", 10)));
        long regarder = Math.max(5, c.getLong("catalogue.regarder-secondes", 30));
        ScheduledExecutorService f = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "SHEntretien-catalogue");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
        fil = f;
        ouvrir(c, k);
        // les ticks ne passent qu'une fois le serveur démarré, donc après l'activation du dernier plugin
        long attendre = Math.max(20L, c.getLong("catalogue.attendre-secondes", 45L) * 20L - plugin.getServer().getCurrentTick());
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            relireCommandes(k, f);
            try {
                f.scheduleWithFixedDelay(() -> regarder(k, f, entreDocumentations), 0, regarder, TimeUnit.SECONDS);
            } catch (RejectedExecutionException e) {
                // éteint pendant l'attente
            }
        }, attendre);
    }

    private static String valeurs(YamlConfiguration c, String section) {
        ConfigurationSection s = c.getConfigurationSection(section);
        return s == null ? "" : s.getValues(true).entrySet().stream().filter(e -> !(e.getValue() instanceof ConfigurationSection)).toList().toString();
    }

    private Catalogue construire(YamlConfiguration c, Path racine) {
        Map<String, String> synonymes = new HashMap<>();
        ConfigurationSection s = c.getConfigurationSection("catalogue.synonymes");
        if (s != null) {
            s.getKeys(false).forEach(mot -> synonymes.put(mot, s.getString(mot, "")));
        }
        Tri tri = new Tri(c.getStringList("catalogue.dossiers-exclus"), c.getStringList("catalogue.fichiers-exclus"), c.getStringList("catalogue.second-plan"),
                c.getStringList("catalogue.tus-aux-joueurs"), Math.max(1, c.getLong("catalogue.fichier-max-ko", 512)) * 1024);
        List<Dossier> dossiers = new ArrayList<>();
        String nom = c.getString("catalogue.serveur", "").strip();
        dossiers.add(new Dossier(nom.isEmpty() ? racine.getFileName().toString().toLowerCase(Locale.ROOT) : nom.toLowerCase(Locale.ROOT), racine.resolve("plugins")));
        for (String v : c.getStringList("catalogue.voisins")) {
            String[] m = v.strip().split("\\s+", 2);
            Path p = m.length < 2 ? null : racine.resolve(m[1]).normalize();
            if (p == null || !Files.isDirectory(p)) {
                plugin.getLogger().warning("catalogue.voisins : « " + v + " » n'est pas « nom dossier » d'un serveur de cette machine, ses réglages manqueront");
                continue;
            }
            dossiers.add(new Dossier(m[0].toLowerCase(Locale.ROOT), p));
        }
        Catalogue k = new Catalogue(new Mots(synonymes), tri, dossiers, REPOS);
        k.nomsDuJeu(c.getString("catalogue.noms-du-jeu", ""));
        return k;
    }

    /** Ouvre l'accès des IA. Sa clé est tirée au hasard et écrite dans config.yml la première fois. */
    private void ouvrir(YamlConfiguration c, Catalogue k) {
        int port = c.getInt("acces-ia.port", 0);
        if (port <= 0) {
            return;
        }
        String cle = c.getString("acces-ia.cle", "").strip();
        try {
            if (cle.length() < 32) {
                byte[] b = new byte[32];
                new SecureRandom().nextBytes(b);
                cle = HexFormat.of().formatHex(b);
                FichierConfig.ecrireValeurs(plugin, "config.yml", "acces-ia", Map.of("cle", '"' + cle + '"'));
                c.set("acces-ia.cle", cle);
                enService = valeurs(c, "catalogue") + valeurs(c, "acces-ia");
            }
            porte = new Porte(port, cle, () -> k, plugin.getLogger());
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().warning("Accès des IA fermé, port " + port + " : " + e.getMessage());
            // un port pris un instant se rouvre au prochain rechargement
            enService = "";
        }
    }

    void arreter() {
        enService = "";
        if (porte != null) {
            porte.fermer();
            porte = null;
        }
        if (fil != null) {
            fil.shutdownNow();
            fil = null;
        }
        catalogue = null;
    }

    // ------------------------------------------------------------------ regard (fil du catalogue)

    private void regarder(Catalogue k, ScheduledExecutorService f, long entreDocumentations) {
        try {
            if (commandesARelire) {
                commandesARelire = false;
                plugin.getServer().getScheduler().runTask(plugin, () -> relireCommandes(k, f));
            }
            long maintenant = System.currentTimeMillis();
            if (base != null && maintenant - documentationRegardee > entreDocumentations) {
                documentationRegardee = maintenant;
                Documentation d = base.lire();
                if (d != null) {
                    k.documentation(d);
                }
            }
            boolean premiere = !k.pret();
            k.rafraichir();
            if (premiere) {
                Catalogue.Resume r = k.resume();
                plugin.getLogger().info("Catalogue : " + r.entrees() + " réglages, pages et commandes de " + r.plugins() + " plugins, " + r.octets() / 1024 / 1024 + " Mo, lus en "
                        + r.duree() / 1000 + " s" + (porte == null ? "" : ", accès des IA ouvert"));
            }
            dernierProbleme = "";
        } catch (SQLException e) {
            dire("documentation du site illisible, ce qu'on en savait reste : " + e.getMessage());
        } catch (RuntimeException | LinkageError | StackOverflowError e) {
            if (!Thread.currentThread().isInterrupted()) {
                dire(e.toString());
            }
        }
    }

    /** Une fois par problème, en information : ce n'est pas une panne du serveur, et le regard suivant réessaie. */
    private void dire(String probleme) {
        if (!probleme.equals(dernierProbleme)) {
            dernierProbleme = probleme;
            plugin.getLogger().info("Catalogue : " + probleme);
        }
    }

    // ------------------------------------------------------------------ commandes

    @EventHandler(priority = EventPriority.MONITOR)
    public void ajoute(PluginEnableEvent e) {
        commandesARelire = true;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void retire(PluginDisableEvent e) {
        commandesARelire = true;
    }

    /** Fil du jeu : copie la table des commandes, le reste se fait sur le fil du catalogue. */
    private void relireCommandes(Catalogue k, ScheduledExecutorService f) {
        List<Map.Entry<String, Command>> table = new ArrayList<>(4_096);
        // par entrySet() seulement : le forEach de la table de Paper ne voit aucune commande
        for (Map.Entry<String, Command> e : plugin.getServer().getCommandMap().getKnownCommands().entrySet()) {
            table.add(Map.entry(e.getKey(), e.getValue()));
        }
        try {
            f.execute(() -> k.commandes(commandes(table)));
        } catch (RejectedExecutionException e) {
            // éteint entre-temps
        }
    }

    private List<Catalogue.Commande> commandes(List<Map.Entry<String, Command>> table) {
        Map<Command, Set<String>> libelles = new IdentityHashMap<>();
        table.forEach(e -> libelles.computeIfAbsent(e.getValue(), x -> new TreeSet<>()).add(e.getKey().toLowerCase(Locale.ROOT)));
        List<Catalogue.Commande> l = new ArrayList<>();
        libelles.forEach((c, noms) -> {
            String nom = c.getName().toLowerCase(Locale.ROOT);
            String court = nom.substring(nom.indexOf(':') + 1);
            String proprietaire = c instanceof PluginIdentifiableCommand p ? p.getPlugin().getName()
                    : noms.stream().filter(x -> x.indexOf(':') > 0).map(x -> x.substring(0, x.indexOf(':'))).findFirst().orElse("serveur");
            if (!noms.contains(court) || court.startsWith("/")) {
                return;
            }
            String permission = c.getPermission() == null ? "" : c.getPermission();
            l.add(new Catalogue.Commande(court, noms.stream().filter(x -> x.indexOf(':') < 0 && !x.equals(court)).toList(), c.getDescription(), permission, proprietaire,
                    pourTous(permission)));
        });
        l.sort(java.util.Comparator.comparing(Catalogue.Commande::nom).thenComparing(Catalogue.Commande::plugin));
        return l;
    }

    /** Vrai si tout le monde a la commande, faux si elle est réservée aux op, null si un groupe peut l'avoir reçue. */
    private Boolean pourTous(String permission) {
        if (permission.isBlank()) {
            return true;
        }
        for (String p : permission.split(";")) {
            Permission x = plugin.getServer().getPluginManager().getPermission(p.strip());
            if (x != null && (x.getDefault() == PermissionDefault.TRUE || x.getDefault() == PermissionDefault.NOT_OP)) {
                return true;
            }
        }
        return null;
    }
}
