package org.Cry_Legende.sHEntretien;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginIdentifiableCommand;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Un membre du staff qui recharge un plugin en jeu lit dans son chat ce que ce plugin dit de ses fichiers en console : option mal
 * écrite, valeur du mauvais genre, nom du jeu inconnu. Sans ça, seule la console le sait et le réglage semble simplement ne rien faire.
 */
final class RelaisReglages extends AbstractAppender implements Listener {

    private static final String NOM = "SHEntretien-reglages";
    /** « /shmenu reload », « /shmenu:shmenu reload », « /menu recharger ». */
    private static final Pattern RECHARGE = Pattern.compile("^/(?:[\\w-]+:)?([\\w-]+)(?: \\S+)? (?:reload|recharger)\\b.*", Pattern.CASE_INSENSITIVE);
    private static final Pattern REGLAGE = Pattern.compile("\\.yml\\b", Pattern.CASE_INSENSITIVE);
    private static final long ATTENTE_MS = 4_000;
    private static final int LIGNES_MAX = 8;

    /** @param journal le nom sous lequel écrit le plugin rechargé, null quand le serveur ne sait pas à qui est la commande */
    private record Demande(Player joueur, String commande, String journal, long fin, int[] lignes) {
    }

    private final SHEntretien plugin;
    private final Map<java.util.UUID, Demande> demandes = new ConcurrentHashMap<>();

    RelaisReglages(SHEntretien plugin) {
        super(NOM, null, null, true, Property.EMPTY_ARRAY);
        this.plugin = plugin;
        start();
    }

    /** Sans effet si le relais est déjà posé ; une configuration de log4j relue l'a peut-être retiré. */
    void poser() {
        LoggerConfig racine = racine();
        if (racine.getAppenders().get(NOM) != this) {
            racine.addAppender(this, Level.WARN, null);
        }
    }

    void retirer() {
        racine().removeAppender(NOM);
    }

    private static LoggerConfig racine() {
        return ((LoggerContext) LogManager.getContext(Bukkit.class.getClassLoader(), false)).getConfiguration().getRootLogger();
    }

    /** Le nom de la commande rechargée, null si ce n'est pas un rechargement. */
    static String rechargee(String message) {
        Matcher m = RECHARGE.matcher(message);
        return m.matches() ? m.group(1).toLowerCase(Locale.ROOT) : null;
    }

    /** Le nom sous lequel écrit le plugin de cette commande ou de cet alias, null si le serveur ne le sait pas. */
    private static String journal(String commande) {
        return Bukkit.getCommandMap().getCommand(commande) instanceof PluginIdentifiableCommand c ? c.getPlugin().getLogger().getName() : null;
    }

    /** Commande dont le serveur ne connaît pas le plugin : « shmenu » vaut pour SHMenu, une autre commande du même plugin par son début. */
    static boolean concerne(String commande, String journal) {
        String j = journal.toLowerCase(Locale.ROOT);
        return j.equals(commande) || j.equals("sh" + commande) || commande.startsWith(j);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCommande(PlayerCommandPreprocessEvent e) {
        String commande = rechargee(e.getMessage());
        if (commande != null && e.getPlayer().hasPermission("shentretien.admin.reglages")) {
            poser();
            demandes.put(e.getPlayer().getUniqueId(),
                    new Demande(e.getPlayer(), commande, journal(commande), System.currentTimeMillis() + ATTENTE_MS, new int[1]));
        }
    }

    @Override
    public void append(LogEvent e) {
        if (demandes.isEmpty()) {
            return;
        }
        long maintenant = System.currentTimeMillis();
        demandes.values().removeIf(d -> d.fin < maintenant);
        String journal = e.getLoggerName() == null ? "" : e.getLoggerName();
        String texte = LigneConsole.premiereLigne(e.getMessage().getFormattedMessage());
        if (journal.isEmpty() || !REGLAGE.matcher(texte).find()) {
            return;
        }
        for (Demande d : demandes.values()) {
            if ((d.journal == null ? concerne(d.commande, journal) : d.journal.equals(journal)) && d.lignes[0]++ < LIGNES_MAX) {
                d.joueur.getScheduler().run(plugin, t -> plugin.envoyer(d.joueur, "reglages.ligne", Map.of("plugin", journal), Map.of("ligne", texte)), null);
            }
        }
    }
}
