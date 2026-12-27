package org.Cry_Legende.sHEntretien;

import org.bukkit.command.CommandSender;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** /shentretien pannes : les erreurs de la console déjà vues, le détail d'une seule, ce qu'on en fait, et l'essai du message Discord. */
final class CommandePannes {

    private static final List<String> SOUS = List.of("voir", "ignorer", "test");

    private final SHEntretien plugin;

    CommandePannes(SHEntretien plugin) {
        this.plugin = plugin;
    }

    /** « voir » se fait avec la permission de la liste ; les autres ont la leur. */
    private static boolean permis(CommandSender s, String sous) {
        return sous.equals("voir") || s.hasPermission("shentretien.admin.pannes." + sous);
    }

    /** @param args ce qui suit « pannes » */
    void lancer(CommandSender s, String[] args) {
        AlertePannes alerte = plugin.alerte();
        if (alerte == null) {
            plugin.envoyer(s, "pannes.eteinte", Map.of());
            return;
        }
        if (args.length == 0) {
            liste(s, alerte);
            return;
        }
        String sous = args[0].toLowerCase(Locale.ROOT);
        if (!SOUS.contains(sous)) {
            plugin.envoyer(s, "usage", Map.of("liste", "pannes <" + String.join("|", SOUS.stream().filter(x -> permis(s, x)).toList()) + ">"));
            return;
        }
        if (!permis(s, sous)) {
            plugin.envoyer(s, "permission", Map.of());
            return;
        }
        if (sous.equals("test")) {
            essayer(s, alerte);
            return;
        }
        Panne p = args.length < 2 || !args[1].matches("\\d{1,9}") ? null
                : sous.equals("voir") ? alerte.pannes().numero(Integer.parseInt(args[1])) : alerte.pannes().ignorer(Integer.parseInt(args[1]));
        if (p == null) {
            plugin.envoyer(s, "pannes.numero", Map.of("n", args.length < 2 ? "…" : args[1]));
        } else if (sous.equals("voir")) {
            voir(s, p);
        } else {
            envoyer(s, p.ignoree ? "pannes.ignoree" : "pannes.reprise", p);
        }
    }

    private void liste(CommandSender s, AlertePannes alerte) {
        List<Panne> dernieres = alerte.pannes().dernieres(alerte.reglages().lignes());
        if (dernieres.isEmpty()) {
            plugin.envoyer(s, "pannes.aucune", Map.of());
        } else {
            plugin.envoyer(s, "pannes.titre", Map.of("nombre", AvisDiscord.nombre(alerte.pannes().nombre()),
                    "montrees", String.valueOf(dernieres.size())));
        }
        for (Panne p : dernieres) {
            envoyer(s, "pannes.ligne", p);
        }
        long fin = alerte.pannes().finApprentissage(System.currentTimeMillis());
        if (fin > 0) {
            plugin.envoyer(s, "pannes.apprentissage", Map.of("fin", date(fin)));
        } else if (!Discord.configure(alerte.reglages().webhook())) {
            plugin.envoyer(s, "pannes.sans-webhook", Map.of());
        }
    }

    private void voir(CommandSender s, Panne p) {
        envoyer(s, "pannes.detail.titre", p);
        envoyer(s, "pannes.detail.ligne", p);
        for (String cadre : p.pile) {
            plugin.envoyer(s, "pannes.detail.pile", Map.of(), Map.of("cadre", cadre));
        }
        envoyer(s, "pannes.detail.dates", p);
        if (permis(s, "ignorer")) {
            envoyer(s, p.ignoree ? "pannes.detail.reprendre" : "pannes.detail.ignorer", p);
        }
    }

    private void essayer(CommandSender s, AlertePannes alerte) {
        if (!Discord.configure(alerte.reglages().webhook())) {
            plugin.envoyer(s, "pannes.sans-webhook", Map.of());
            return;
        }
        // l'envoi attend la réponse de Discord : jamais sur le fil principal
        plugin.getServer().getAsyncScheduler().runNow(plugin, tache -> {
            String erreur = alerte.essayer();
            plugin.envoyer(s, erreur == null ? "pannes.essai-envoye" : "pannes.essai-rate", Map.of("erreur", String.valueOf(erreur)));
        });
    }

    /** Un texte sur cette erreur. Ce qui vient de la console s'écrit tel quel, sans que ses « & » changent les couleurs. */
    private void envoyer(CommandSender s, String cle, Panne p) {
        Map<String, String> variables = new LinkedHashMap<>();
        variables.put("n", String.valueOf(p.numero));
        variables.put("fois", AvisDiscord.fois(p.nombre, plugin::texte));
        variables.put("premiere", date(p.premiere));
        variables.put("derniere", date(p.derniere));
        variables.put("etat", plugin.texte("pannes.etats." + (p.ignoree ? "ignoree" : !p.ecartee.isEmpty() ? "ecartee-" + p.ecartee : p.dite ? "connue" : "nouvelle"), Map.of()));
        plugin.envoyer(s, cle, variables, Map.of("nom", p.nom(), "plugin", p.plugin, "ligne", p.ligne, "endroit", p.endroit,
                "resume", p.exception.isEmpty() ? LecteurPannes.couper(p.ligne, 40) : p.exception));
    }

    private String date(long quand) {
        return DateTimeFormatter.ofPattern(plugin.texte("pannes.date", Map.of())).format(Instant.ofEpochMilli(quand).atZone(ZoneId.systemDefault()));
    }

    /** @param args ce qui suit « pannes » */
    List<String> completer(CommandSender s, String[] args) {
        List<String> propositions = new ArrayList<>();
        if (args.length == 1) {
            SOUS.stream().filter(x -> x.startsWith(args[0].toLowerCase(Locale.ROOT)) && permis(s, x)).forEach(propositions::add);
        } else if (args.length == 2 && plugin.alerte() != null && (args[0].equalsIgnoreCase("voir") || args[0].equalsIgnoreCase("ignorer"))
                && permis(s, args[0].toLowerCase(Locale.ROOT))) {
            plugin.alerte().pannes().dernieres(20).stream().map(p -> String.valueOf(p.numero)).filter(n -> n.startsWith(args[1])).forEach(propositions::add);
        }
        return propositions;
    }
}
