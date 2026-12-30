package org.Cry_Legende.sHEntretien.catalogue;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * L'index d'un seul fichier (ou d'une page de documentation, ou des commandes d'un serveur) : ses entrées et les mots de chacune. Un fichier
 * modifié refait le sien sans toucher aux autres. Les textes ne sont pas gardés, ils se relisent dans le fichier.
 */
final class Segment {

    enum Genre { REGLAGE, DOC, COMMANDE }

    /** Les mots de tout le catalogue, chacun avec son numéro. */
    static final class Dictionnaire {
        private final Map<String, Integer> numeros = new ConcurrentHashMap<>(1 << 16);
        private final AtomicInteger suivant = new AtomicInteger();

        int numero(String mot) {
            Integer n = numeros.get(mot);
            return n != null ? n : numeros.computeIfAbsent(mot, m -> suivant.getAndIncrement());
        }

        int connu(String mot) {
            return numeros.getOrDefault(mot, -1);
        }

        int taille() {
            return suivant.get();
        }
    }

    /** Un poids tient sur un octet : 8 pas par unité. */
    private static final float PAS = 8f;

    final Genre genre;
    final String serveur;
    final String nom;
    final boolean secondPlan;
    /** Le fichier au moment où il a été lu, et tout ce dont son index dépend en plus de lui (plugin, documentation, noms du jeu). */
    long date;
    long taille;
    int empreinte;
    long contexte;
    /** Quand il a été fait, et combien de fois de suite il venait de l'être déjà. */
    long lu;
    int relus;
    /** Ce que désigne chaque entrée : chemin d'un réglage, titre d'une section, nom d'une commande. */
    final String[] entrees;
    /** Texte de chaque entrée qui ne se relit pas dans un fichier (page, commande) ; null pour un réglage. */
    final String[] textes;
    private final int[] mots;
    private final int[] depuis;
    private final int[] cibles;
    private final byte[] poids;

    private Segment(Construction c, int[] mots, int[] depuis, int[] cibles, byte[] poids) {
        this.genre = c.genre;
        this.serveur = c.serveur;
        this.nom = c.nom;
        this.secondPlan = c.secondPlan;
        this.entrees = c.entrees.toArray(String[]::new);
        this.textes = c.textes == null ? null : c.textes.toArray(String[]::new);
        this.mots = mots;
        this.depuis = depuis;
        this.cibles = cibles;
        this.poids = poids;
    }

    /** Ajoute à {@code notes} le poids de ce mot dans chaque entrée ; faux si aucune ne l'a. */
    boolean noter(int mot, float idf, float[] notes, byte[] vus) {
        int k = Arrays.binarySearch(mots, mot);
        if (k < 0) {
            return false;
        }
        for (int i = depuis[k]; i < depuis[k + 1]; i++) {
            float tf = (poids[i] & 0xFF) / PAS;
            notes[cibles[i]] += idf * tf * 2.2f / (tf + 1.2f);
            vus[cibles[i]]++;
        }
        return true;
    }

    /** Compte, pour chaque mot, les entrées qui l'ont. */
    void compter(int[] frequences) {
        for (int k = 0; k < mots.length; k++) {
            frequences[mots[k]] += depuis[k + 1] - depuis[k];
        }
    }

    int octets() {
        int n = 64 + mots.length * 8 + cibles.length * 5;
        for (String e : entrees) {
            n += 48 + e.length();
        }
        if (textes != null) {
            for (String t : textes) {
                n += 48 + t.length();
            }
        }
        return n;
    }

    /** Un segment en train de se remplir, entrée par entrée. */
    static final class Construction {
        final Genre genre;
        final String serveur;
        final String nom;
        final boolean secondPlan;
        private final Mots decoupe;
        private final Dictionnaire dictionnaire;
        private final List<String> entrees = new java.util.ArrayList<>();
        private final List<String> textes;
        /** mot (32 bits hauts) et entrée (32 bits bas). */
        private long[] paires = new long[256];
        private float[] valeurs = new float[256];
        private int n;
        private final Map<String, float[]> entree = new HashMap<>();

        Construction(Genre genre, String serveur, String nom, boolean secondPlan, Mots decoupe, Dictionnaire dictionnaire) {
            this.genre = genre;
            this.serveur = serveur;
            this.nom = nom;
            this.secondPlan = secondPlan;
            this.decoupe = decoupe;
            this.dictionnaire = dictionnaire;
            this.textes = genre == Genre.REGLAGE ? null : new java.util.ArrayList<>();
        }

        int nombre() {
            return entrees.size();
        }

        /**
         * Compte les mots d'un texte de l'entrée en cours.
         *
         * @param fois       poids du champ (un nom compte plus qu'une valeur)
         * @param longueur   nombre de mots habituel de ce champ : au-delà, chaque mot compte moins
         * @param reduction  0 : la longueur ne compte pas ; 1 : elle compte entièrement
         */
        Construction champ(String texte, float fois, float longueur, float reduction, int max) {
            if (texte.isEmpty()) {
                return this;
            }
            Map<String, int[]> comptes = new HashMap<>();
            int[] total = {0};
            decoupe.chaque(texte, max, m -> {
                comptes.computeIfAbsent(m, x -> new int[1])[0]++;
                total[0]++;
            });
            float division = 1 - reduction + reduction * total[0] / longueur;
            comptes.forEach((m, c) -> entree.computeIfAbsent(m, x -> new float[1])[0] += fois * c[0] / division);
            return this;
        }

        /** Termine l'entrée en cours. */
        void finir(String designation, String texte) {
            int e = entrees.size();
            entrees.add(designation);
            if (textes != null) {
                textes.add(texte);
            }
            entree.forEach((m, p) -> {
                if (n == paires.length) {
                    paires = Arrays.copyOf(paires, n * 2);
                    valeurs = Arrays.copyOf(valeurs, n * 2);
                }
                paires[n] = (long) dictionnaire.numero(m) << 32 | e;
                valeurs[n++] = p[0];
            });
            entree.clear();
        }

        Segment segment() {
            Integer[] ordre = new Integer[n];
            for (int i = 0; i < n; i++) {
                ordre[i] = i;
            }
            Arrays.sort(ordre, (a, b) -> Long.compare(paires[a], paires[b]));
            int[] mots = new int[n];
            int[] depuis = new int[n + 1];
            int[] cibles = new int[n];
            byte[] poids = new byte[n];
            int k = -1;
            for (int i = 0; i < n; i++) {
                int mot = (int) (paires[ordre[i]] >>> 32);
                if (k < 0 || mots[k] != mot) {
                    mots[++k] = mot;
                    depuis[k] = i;
                }
                cibles[i] = (int) paires[ordre[i]];
                poids[i] = (byte) Math.max(1, Math.min(255, Math.round(valeurs[ordre[i]] * PAS)));
            }
            k++;
            depuis[k] = n;
            return new Segment(this, Arrays.copyOf(mots, k), Arrays.copyOf(depuis, k + 1), cibles, poids);
        }
    }
}
