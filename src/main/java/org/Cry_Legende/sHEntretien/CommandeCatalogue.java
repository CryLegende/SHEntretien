package org.Cry_Legende.sHEntretien;

import org.Cry_Legende.sHEntretien.catalogue.Catalogue;
import org.Cry_Legende.sHEntretien.catalogue.Porte;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** {@code /shentretien chercher} et {@code /shentretien lire} : le catalogue des réglages, pour l'équipe. */
final class CommandeCatalogue {

    /** Réponses d'une recherche, et caractères d'un réglage lu avant que ses parties soient énumérées. */
    private static final int REPONSES = 10;
    private static final int CARACTERES = 2_500;
    private static final int VALEUR_EN_JEU = 60;

    private final SHEntretien plugin;
    private final TenueCatalogue tenue;

    CommandeCatalogue(SHEntretien plugin, TenueCatalogue tenue) {
        this.plugin = plugin;
        this.tenue = tenue;
    }

    void lancer(CommandSender qui, String sous, String reste) {
        Catalogue c = tenue.catalogue();
        if (c == null || !c.pret()) {
            plugin.envoyer(qui, c == null ? "catalogue.eteint" : "catalogue.prepare", Map.of());
        } else if (reste.isBlank()) {
            plugin.envoyer(qui, "catalogue." + sous + "-usage", Map.of());
        } else {
            // la recherche relit les fichiers trouvés : jamais sur le fil du jeu
            plugin.getServer().getAsyncScheduler().runNow(plugin, t -> {
                if (sous.equals("lire")) {
                    lire(qui, c, reste);
                } else {
                    chercher(qui, c, reste);
                }
            });
        }
    }

    private void chercher(CommandSender qui, Catalogue c, String mots) {
        Catalogue.Trouvailles t = c.trouver(new Catalogue.Demande(List.of(mots), REPONSES, Set.of(), "", Catalogue.Public.EQUIPE));
        if (t.reponses().isEmpty()) {
            t = c.trouver(new Catalogue.Demande(List.of(mots), REPONSES, Set.of(), "tous", Catalogue.Public.EQUIPE));
        }
        if (t.reponses().isEmpty()) {
            plugin.envoyer(qui, "catalogue.rien", Map.of(), Map.of("mots", mots));
            return;
        }
        plugin.envoyer(qui, "catalogue.titre", Map.of("nombre", String.valueOf(t.reponses().size())), Map.of("mots", mots));
        for (Catalogue.Reponse r : t.reponses()) {
            // dans le chat, une réponse tient en deux ou trois lignes : le reste se lit au clic
            String valeur = qui instanceof Player ? Catalogue.court(r.valeur(), VALEUR_EN_JEU) : r.valeur();
            plugin.envoyer(qui, r.sens().isEmpty() ? "catalogue.ligne-sans-sens" : "catalogue.ligne", Map.of("reference", r.reference()),
                    Map.of("valeur", r.valeur().startsWith(" ") ? " " + valeur.strip() : valeur, "sens", r.sens()));
        }
        if (!t.aussi().isEmpty()) {
            plugin.envoyer(qui, "catalogue.aussi", Map.of(), Map.of("liste", String.join(", ", t.aussi())));
        }
    }

    private void lire(CommandSender qui, Catalogue c, String reference) {
        for (String ligne : c.lire(reference, Catalogue.Public.EQUIPE, CARACTERES).split("\n")) {
            plugin.envoyer(qui, "catalogue.lecture", Map.of(), Map.of("ligne", ligne));
        }
    }

    /** Les lignes du catalogue dans {@code /shentretien statut}. */
    void statut(CommandSender qui) {
        Catalogue c = tenue.catalogue();
        if (c == null || !c.pret()) {
            plugin.envoyer(qui, c == null ? "catalogue.eteint" : "catalogue.prepare", Map.of());
            return;
        }
        Catalogue.Resume r = c.resume();
        plugin.envoyer(qui, "catalogue.statut", Map.of("entrees", AvisDiscord.nombre(r.entrees()), "plugins", String.valueOf(r.plugins()), "fichiers", AvisDiscord.nombre(r.fichiers()),
                "pages", String.valueOf(r.pages()), "commandes", AvisDiscord.nombre(r.commandes()), "mo", String.valueOf(r.octets() / 1024 / 1024)));
        Porte p = tenue.porte();
        plugin.envoyer(qui, p == null ? "catalogue.acces-ferme" : "catalogue.acces", p == null ? Map.of()
                : Map.of("port", String.valueOf(p.port), "demandes", AvisDiscord.nombre(p.demandes())));
        if (!r.illisibles().isEmpty()) {
            plugin.envoyer(qui, "catalogue.illisibles", Map.of("nombre", String.valueOf(r.illisibles().size())),
                    Map.of("liste", String.join(", ", r.illisibles().entrySet().stream().limit(6).map(e -> e.getKey() + " (" + e.getValue() + ")").toList())));
        }
    }

    /** Le nom d'un plugin, pour commencer une lecture. */
    List<String> completer(String debut) {
        Catalogue c = tenue.catalogue();
        String d = debut.toLowerCase(Locale.ROOT);
        return c == null ? List.of() : c.plugins().stream().filter(x -> x.toLowerCase(Locale.ROOT).startsWith(d)).limit(40).toList();
    }
}
