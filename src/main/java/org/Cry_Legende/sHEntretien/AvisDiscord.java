package org.Cry_Legende.sHEntretien;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Le message Discord d'un avis de l'alerte panne : les erreurs nouvelles, ou la fin de l'apprentissage. */
final class AvisDiscord {

    /** Les textes de messages.yml. */
    @FunctionalInterface
    interface Textes {
        String texte(String cle, Map<String, String> variables);
    }

    private static final int COULEUR = 0xE67E22;
    /** Place des erreurs dans l'encart : Discord en refuse un de plus de 4 096 caractères, et il faut encore dire combien d'autres il y a. */
    private static final int CORPS_MAX = 3900;

    private AvisDiscord() {
    }

    static String ecrire(Pannes.Avis avis, ReglagesPannes reglages, String serveur, Textes textes) {
        Map<String, String> communes = new LinkedHashMap<>();
        communes.put("serveur", serveur);
        String titre;
        String corps;
        if (avis.apprises() >= 0) {
            communes.put("nombre", nombre(avis.apprises()));
            titre = "appris-titre";
            corps = textes.texte("pannes.discord.appris", communes);
        } else {
            communes.put("nombre", nombre(avis.nouvelles().size()));
            titre = avis.nouvelles().size() == 1 ? "titre-une" : "titre";
            corps = erreurs(avis.nouvelles(), reglages.parMessage(), textes);
        }
        return Discord.encart(reglages.nom(), textes.texte("pannes.discord." + titre, communes), corps,
                textes.texte("pannes.discord.pied", communes), COULEUR);
    }

    /** L'alerte d'un arrêt bloqué, écrite au démarrage qui le suit. */
    static String arret(GardeArret.Rapport r, ReglagesPannes reglages, String serveur, Textes textes) {
        Map<String, String> valeurs = Map.of("serveur", serveur, "nom", code(r.nom()), "secondes", String.valueOf(r.secondes()),
                "endroit", code(r.endroit()), "autres", code(String.join(", ", r.autres())));
        String corps = textes.texte(r.nom().isEmpty() ? "pannes.discord.arret-sans-plugin" : "pannes.discord.arret", valeurs);
        return Discord.encart(reglages.nom(), textes.texte("pannes.discord.arret-titre", valeurs), corps,
                textes.texte("pannes.discord.arret-pied", valeurs), COULEUR);
    }

    private static String erreurs(List<Panne> nouvelles, int max, Textes textes) {
        StringBuilder corps = new StringBuilder();
        int montrees = 0;
        for (Panne p : nouvelles) {
            String bloc = textes.texte(p.endroit.isEmpty() ? "pannes.discord.panne-sans-endroit" : "pannes.discord.panne",
                    Map.of("n", String.valueOf(p.numero), "nom", p.nom(), "plugin", p.plugin, "version", p.version,
                            "fois", fois(p.nombre, textes), "ligne", code(p.ligne), "endroit", code(p.endroit)));
            if (!p.revient.isEmpty()) {
                bloc += "\n" + textes.texte("pannes.discord.revient-" + p.revient,
                        Map.of("avant", p.revientDe, "apres", p.version));
            }
            if (montrees == max || corps.length() + bloc.length() > CORPS_MAX) {
                break;
            }
            corps.append(corps.isEmpty() ? "" : "\n").append(bloc);
            montrees++;
        }
        int autres = nouvelles.size() - montrees;
        if (autres > 0) {
            corps.append('\n').append(textes.texte(autres == 1 ? "pannes.discord.autre" : "pannes.discord.autres", Map.of("nombre", nombre(autres))));
        }
        return corps.toString();
    }

    /** Un texte écrit entre accents graves dans Discord : il ne peut pas en sortir. */
    private static String code(String texte) {
        return texte.replace('`', '\'');
    }

    /** « 1 fois », « 1 250 fois ». */
    static String fois(long nombre, Textes textes) {
        return textes.texte(nombre == 1 ? "pannes.fois-une" : "pannes.fois", Map.of("nombre", nombre(nombre)));
    }

    /** « 1 250 ». */
    static String nombre(long nombre) {
        return String.format(java.util.Locale.ROOT, "%,d", nombre).replace(',', ' ');
    }
}
