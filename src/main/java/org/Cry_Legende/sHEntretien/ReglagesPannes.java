package org.Cry_Legende.sHEntretien;

import org.bukkit.configuration.file.YamlConfiguration;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * La section « pannes » de config.yml, lue une fois par chargement. Durées en millisecondes.
 *
 * @param apprentissage  temps, à la première mise en route, où tout est appris sans rien signaler
 * @param oublier        silence au bout duquel une panne est oubliée
 * @param regrouper      attente entre la première nouveauté et le message
 * @param apresDemarrage temps après un démarrage avant lequel rien ne part
 * @param intervalle     temps minimal entre deux messages
 * @param silenceJours   jours pleins sans une erreur après lesquels son retour est redit (0 : jamais)
 * @param regrouperRetours attente avant de redire les erreurs revenues, pour les réunir en un seul message
 * @param ecarterCommandes une erreur pendant une commande tapée par l'équipe ne fait pas de carte
 * @param rechargement     temps après la désactivation d'un plugin en jeu où les motifs de coupures comptent
 * @param coupures         motifs sans carte pendant un arrêt ou un rechargement
 * @param lignesEcartees   motifs toujours sans carte, mais gardés dans la liste
 * @param toujoursDire     motifs signalés quoi qu'il arrive
 * @param passageres       motifs des services extérieurs : une erreur n'est signalée que si elle revient
 * @param passageresFois   minutes différentes où elle doit être arrivée pour être signalée
 * @param passageresDuree  temps pendant lequel ces minutes sont comptées
 */
record ReglagesPannes(boolean active, List<String> nosPlugins, long apprentissage, long oublier, long regrouper, long apresDemarrage,
                      long intervalle, int silenceJours, long regrouperRetours, int parMessage, int memoireMax, int lignes, List<Pattern> ignores,
                      String webhook, String nom, String serveur, boolean ecarterCommandes, long rechargement, List<Pattern> coupures,
                      List<Pattern> lignesEcartees, List<Pattern> toujoursDire, List<Pattern> passageres, int passageresFois,
                      long passageresDuree) {

    /** @param avertir reçoit une ligne pour chaque motif illisible, qui est laissé de côté */
    static ReglagesPannes lire(YamlConfiguration c, Consumer<String> avertir) {
        List<Pattern> ignores = motifs(c, "pannes.ignores", avertir);
        return new ReglagesPannes(c.getBoolean("pannes.active", true),
                c.getStringList("pannes.nos-plugins").stream().filter(d -> !d.isBlank()).toList(),
                duree(c, "pannes.apprentissage-heures", 24, Duration.ofHours(1)),
                Math.max(1, duree(c, "pannes.oublier-jours", 30, Duration.ofDays(1))),
                duree(c, "pannes.regrouper-secondes", 60, Duration.ofSeconds(1)),
                duree(c, "pannes.apres-demarrage-secondes", 120, Duration.ofSeconds(1)),
                duree(c, "pannes.intervalle-minutes", 10, Duration.ofMinutes(1)),
                Math.max(0, c.getInt("pannes.silence-jours", 7)),
                duree(c, "pannes.revenues-regrouper-minutes", 60, Duration.ofMinutes(1)),
                Math.max(1, c.getInt("pannes.par-message", 8)),
                Math.max(10, c.getInt("pannes.memoire-max", 2000)),
                Math.max(1, c.getInt("pannes.lignes", 10)),
                ignores,
                c.getString("pannes.discord.webhook", ""), c.getString("pannes.discord.nom", "SkyHand"),
                c.getString("pannes.discord.serveur", ""),
                c.getBoolean("pannes.ecartes.commandes", true),
                duree(c, "pannes.ecartes.rechargement-secondes", 30, Duration.ofSeconds(1)),
                motifs(c, "pannes.ecartes.arret-et-rechargement", avertir),
                motifs(c, "pannes.ecartes.lignes", avertir),
                motifs(c, "pannes.ecartes.toujours-signaler", avertir),
                motifs(c, "pannes.passageres.lignes", avertir),
                Math.max(1, c.getInt("pannes.passageres.fois", 5)),
                duree(c, "pannes.passageres.minutes", 60, Duration.ofMinutes(1)));
    }

    private static List<Pattern> motifs(YamlConfiguration c, String cle, Consumer<String> avertir) {
        List<Pattern> motifs = new ArrayList<>();
        for (String motif : c.getStringList(cle)) {
            try {
                motifs.add(Pattern.compile(motif, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL));
            } catch (PatternSyntaxException e) {
                avertir.accept(cle + " : « " + motif + " » n'est pas une expression régulière, laissée de côté (" + e.getDescription() + ")");
            }
        }
        return List.copyOf(motifs);
    }

    private static long duree(YamlConfiguration c, String cle, int defaut, Duration unite) {
        return Math.max(0, c.getLong(cle, defaut)) * unite.toMillis();
    }

    /** Vrai pour le journal d'un de nos plugins (pannes.nos-plugins). */
    boolean deNous(String journal) {
        return nosPlugins.stream().anyMatch(journal::startsWith);
    }

    /** Vrai si un motif de pannes.ignores reconnaît cette ligne. */
    boolean ignore(LigneConsole l) {
        if (ignores.isEmpty()) {
            return false;
        }
        String brute = l.brute();
        for (Pattern motif : ignores) {
            if (motif.matcher(brute).find()) {
                return true;
            }
        }
        return false;
    }
}
