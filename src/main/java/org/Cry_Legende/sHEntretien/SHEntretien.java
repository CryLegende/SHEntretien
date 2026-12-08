package org.Cry_Legende.sHEntretien;

import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.permissions.Permission;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Entretien du serveur fait par le serveur lui-même : la garde d'arrêt (coupe la JVM d'un arrêt bloqué) et, à chaque
 * démarrage, la purge du journal de la banque des îles avant que SuperiorSkyblock2 n'ouvre sa base.
 */
public final class SHEntretien extends JavaPlugin implements TabExecutor {

    private static final List<String> SOUS_COMMANDES = List.of("statut", "reload");

    private YamlConfiguration config;
    private YamlConfiguration messages;
    private GardeArret garde;
    private ConversionProgres progres;
    /** Ce que la purge a fait à ce démarrage, pour /shentretien statut. */
    private String bilanPurge = "pas encore faite";

    @Override
    public void onLoad() {
        try {
            this.config = FichierConfig.charger(this, "config.yml");
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().severe("config.yml illisible, valeurs du jar utilisées : " + e.getMessage());
            this.config = valeursDuJar("config.yml");
        }
        this.bilanPurge = purgerBanque();
        getLogger().info("Journal de la banque des îles : " + this.bilanPurge);
    }

    @Override
    public void onEnable() {
        declarerPermissions();
        try {
            this.messages = FichierConfig.charger(this, "messages.yml");
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().severe("messages.yml illisible, textes du jar utilisés : " + e.getMessage());
            this.messages = valeursDuJar("messages.yml");
        }
        demarrerGarde();
        this.progres = ConversionProgres.demarrer(this);
        PluginCommand commande = getCommand("shentretien");
        if (commande != null) {
            commande.setExecutor(this);
            commande.setTabCompleter(this);
        }
    }

    @Override
    public void onDisable() {
        if (this.progres != null) {
            this.progres.arreter();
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

    private void demarrerGarde() {
        if (this.garde != null) {
            this.garde.arreter();
            this.garde = null;
        }
        if (this.config.getBoolean("garde-arret.active", true)) {
            this.garde = new GardeArret(getServer(), getLogger(), Math.max(10, this.config.getInt("garde-arret.secondes", 300)));
            this.garde.demarrer();
        }
    }

    /** Un premier chargement à chaud n'enregistre pas les permissions de plugin.yml : elles le sont ici quand il en manque. */
    private void declarerPermissions() {
        PluginManager gestion = getServer().getPluginManager();
        for (Permission permission : getPluginMeta().getPermissions()) {
            if (gestion.getPermission(permission.getName()) == null) {
                gestion.addPermission(permission);
            }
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

    private void envoyer(CommandSender destinataire, String cle, Map<String, String> variables) {
        String texte = this.messages == null ? null : this.messages.getString(cle);
        if (texte == null || texte.isEmpty()) {
            return;
        }
        for (Map.Entry<String, String> variable : variables.entrySet()) {
            texte = texte.replace("{" + variable.getKey() + "}", variable.getValue());
        }
        destinataire.sendMessage(LegacyComponentSerializer.legacyAmpersand().deserialize(texte));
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
            envoyer(expediteur, "recharge", Map.of());
        } catch (IOException | InvalidConfigurationException e) {
            envoyer(expediteur, "recharge-erreur", Map.of("fichier", fichier, "erreur", String.valueOf(e.getMessage())));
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
        }
        return propositions;
    }
}
