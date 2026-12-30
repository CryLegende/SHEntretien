package org.Cry_Legende.sHEntretien.catalogue;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Ce que le catalogue lit et dans quel ordre il le montre : dossiers et fichiers jamais lus (données des joueurs), taille limite, fichiers
 * de second plan (exemples, dictionnaires, copies), montrés après les autres, et ce qui se tait quand la réponse est pour un joueur.
 */
public final class Tri {

    static final String TU = "«ne se dit pas»";
    private static final Pattern POURCENTAGE = Pattern.compile("(?<![\\w%])\\d+(?:[.,]\\d+)?[ \\u00A0]?%(?!\\w)");

    /** Groupe vide qui marque une exception au début d'un motif. */
    private static final String SAUF = "(?:)";

    private final List<Pattern> dossiers;
    private final List<Pattern> fichiers;
    private final List<Pattern> seconds;
    /** Un nom de fichier ou de réglage qui ne se dit pas aux joueurs ; null : aucun. */
    private final Pattern tu;
    /** Le même dans un texte, avec sa valeur : « chance: 5 ». */
    private final Pattern tuDansTexte;
    private final long octetsMax;

    /**
     * @param dossiers noms de dossiers jamais lus, à toute profondeur ({@code *} : n'importe quels caractères)
     * @param fichiers motifs de fichiers jamais lus, relatifs à plugins/ ({@code *} dans un nom, {@code **} pour des sous-dossiers)
     * @param seconds  motifs de fichiers de second plan, écrits pareil
     * @param tus      mots sans accent : un fichier ou un réglage dont le nom en contient un ne se dit pas aux joueurs
     */
    public Tri(List<String> dossiers, List<String> fichiers, List<String> seconds, List<String> tus, long octetsMax) {
        this.dossiers = motifs(dossiers);
        this.fichiers = motifs(fichiers);
        this.seconds = motifs(seconds);
        String mots = String.join("|", tus.stream().map(x -> Mots.plat(x.strip())).filter(x -> !x.isEmpty()).map(Pattern::quote).toList());
        this.tu = mots.isEmpty() ? null : Pattern.compile(mots);
        this.tuDansTexte = mots.isEmpty() ? null : Pattern.compile("([\\w.\\-]*(?:" + mots + ")[\\w.\\-]*[\"']?\\s*[:=]\\s*[\"']?)[^\\n,;/}\\])\"'«]+", Pattern.CASE_INSENSITIVE);
        this.octetsMax = Math.max(1024, octetsMax);
    }

    /** Vrai si ce fichier ou ce chemin de réglage ne se dit pas aux joueurs (« quetes/secretes/… », « lot.chance »). */
    boolean tu(String nom) {
        return tu != null && tu.matcher(Mots.plat(nom)).find();
    }

    /** Un texte destiné aux joueurs, sans la valeur de ce qui se tait ; un pourcentage y est presque toujours une chance. */
    String taire(String texte) {
        return tuDansTexte == null ? texte : POURCENTAGE.matcher(tuDansTexte.matcher(texte).replaceAll("$1" + TU)).replaceAll(TU);
    }

    boolean dossierExclu(String nom) {
        return un(dossiers, nom);
    }

    boolean fichierExclu(String relatif) {
        return un(fichiers, relatif);
    }

    boolean secondPlan(String relatif) {
        return un(seconds, relatif);
    }

    long octetsMax() {
        return octetsMax;
    }

    /** Vrai si un motif prend ce texte, et qu'aucune exception (« ! ») ne l'en sort. */
    static boolean un(List<Pattern> motifs, String texte) {
        boolean pris = false;
        for (Pattern p : motifs) {
            boolean exception = p.pattern().startsWith(SAUF);
            if ((!pris || exception) && p.matcher(texte).matches()) {
                if (exception) {
                    return false;
                }
                pris = true;
            }
        }
        return pris;
    }

    /** {@code **} traverse les dossiers, {@code *} reste dans un nom ; majuscules ou non ; {@code !} devant une exception. */
    static List<Pattern> motifs(List<String> globs) {
        List<Pattern> l = new ArrayList<>();
        for (String brut : globs) {
            String g = brut.strip();
            StringBuilder s = new StringBuilder();
            if (g.startsWith("!")) {
                g = g.substring(1).strip();
                s.append(SAUF);
            }
            if (g.isEmpty()) {
                continue;
            }
            for (int i = 0; i < g.length(); i++) {
                char c = g.charAt(i);
                if (c == '*' && i + 1 < g.length() && g.charAt(i + 1) == '*') {
                    i++;
                    if (i + 1 < g.length() && g.charAt(i + 1) == '/') {
                        i++;
                        s.append("(?:.*/)?");
                    } else {
                        s.append(".*");
                    }
                } else if (c == '*') {
                    s.append("[^/]*");
                } else {
                    s.append(Pattern.quote(String.valueOf(c)));
                }
            }
            l.add(Pattern.compile(s.toString(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE));
        }
        return List.copyOf(l);
    }
}
