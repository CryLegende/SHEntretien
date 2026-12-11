package org.Cry_Legende.sHEntretien;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Une version de Minecraft (« 26.4 », « 1.21.8 ») ou le nom d'un dossier de plugin propre à une version
 * (« v26_3 », « v1_21_R3 »), sous une forme comparable.
 *
 * <p>Deux versions sont « de la même ligne » quand leur majeure et leur mineure sont égales : un plugin qui
 * livre un module {@code v26_4} est prêt pour 26.4 comme pour 26.4.1, puisque Mojang ne change pas le
 * protocole dans un correctif. Le troisième nombre (le correctif d'une version de jeu, la révision
 * {@code _R3} d'un module) ne sert qu'à classer entre elles des versions de la même ligne.
 */
record VersionJeu(int majeure, int mineure, int troisieme, String texte) implements Comparable<VersionJeu> {

    /** « 26.4 », « 26.4.1 », « 1.21.8 », « 26.4-rc1 », « DivineMC 26.4 ». */
    private static final Pattern JEU = Pattern.compile("(\\d+)\\.(\\d+)(?:\\.(\\d+))?");
    /** « v26_3 », « 26_3 », « v1_21_R3 », « 1_21_R3 » ; rien d'autre ne doit passer. */
    private static final Pattern MODULE = Pattern.compile("v?(\\d+)_(\\d+)(?:_R(\\d+))?");
    /** Un côté d'un paquet de passage : « v26_3 », « 1_21_5 », « 1_21_R3 », « 1_21 ». */
    private static final Pattern COTE = Pattern.compile("v?(\\d+)_(\\d+)(?:_R?\\d+)?");

    /**
     * Lit une version de Minecraft. Le texte peut porter autre chose autour : le premier nombre de la forme
     * majeure.mineure est pris.
     *
     * @return la version, ou null quand le texte n'en contient pas
     */
    static VersionJeu depuisJeu(String texte) {
        if (texte == null) {
            return null;
        }
        Matcher m = JEU.matcher(texte);
        if (!m.find()) {
            return null;
        }
        return new VersionJeu(nombre(m.group(1)), nombre(m.group(2)), m.group(3) == null ? 0 : nombre(m.group(3)), m.group());
    }

    /**
     * Lit le nom d'un dossier de module propre à une version. Le nom doit être exactement un nom de module :
     * un dossier « v2 », « version_1 » ou « v26_3_R1 » ne donne rien.
     *
     * @return le module, ou null quand le nom n'en est pas un
     */
    static VersionJeu depuisModule(String nom) {
        if (nom == null) {
            return null;
        }
        Matcher m = MODULE.matcher(nom);
        if (!m.matches()) {
            return null;
        }
        int majeure = nombre(m.group(1));
        boolean revision = m.group(3) != null;
        // Deux formes existent, et rien d'autre : v1_21_R3 jusqu'à 1.21, v26_3 depuis que Mojang numérote par
        // année. Le plancher à 20 écarte un paquet du plugin lui-même qui ressemblerait à un module (« v2_0 »).
        boolean ancienne = majeure == 1 && revision;
        boolean recente = majeure >= 20 && !revision;
        if (!ancienne && !recente) {
            return null;
        }
        return new VersionJeu(majeure, nombre(m.group(2)), revision ? nombre(m.group(3)) : 0,
                nom.startsWith("v") ? nom : "v" + nom);
    }

    /**
     * Lit un nom de paquet de passage d'une version à l'autre, comme la famille Via les nomme. ViaVersion monte
     * (« v26_3to26_4 »), ViaBackwards descend (« v26_3to26_2 ») : dans les deux cas c'est la plus haute des deux
     * versions qui dit jusqu'où le plugin sait aller sur un serveur.
     *
     * @return la plus haute des deux versions, ou null quand le nom n'est pas un passage
     */
    static VersionJeu depuisPasserelle(String nom) {
        if (nom == null) {
            return null;
        }
        VersionJeu meilleure = null;
        // « to » peut apparaître plusieurs fois dans un nom : on garde la coupure dont les deux côtés se lisent
        for (int coupe = nom.indexOf("to"); coupe > 0; coupe = nom.indexOf("to", coupe + 1)) {
            VersionJeu gauche = cote(nom.substring(0, coupe));
            VersionJeu droite = cote(nom.substring(coupe + 2));
            if (gauche == null || droite == null) {
                continue;
            }
            VersionJeu haute = gauche.compareTo(droite) >= 0 ? gauche : droite;
            if (meilleure == null || haute.compareTo(meilleure) > 0) {
                meilleure = haute;
            }
        }
        return meilleure;
    }

    /** Un côté d'un paquet de passage, ramené à sa ligne : le correctif n'y apporte rien. */
    private static VersionJeu cote(String texte) {
        Matcher m = COTE.matcher(texte);
        if (!m.matches()) {
            return null;
        }
        int majeure = nombre(m.group(1));
        if (majeure != 1 && majeure < 20) {
            return null;
        }
        int mineure = nombre(m.group(2));
        return new VersionJeu(majeure, mineure, 0, "v" + majeure + "_" + mineure);
    }

    private static int nombre(String texte) {
        try {
            return Integer.parseInt(texte);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Vrai quand les deux versions ont la même majeure et la même mineure (26.4 et 26.4.1, 1.21 et 1.21.8). */
    boolean memeLigne(VersionJeu autre) {
        return autre != null && this.majeure == autre.majeure && this.mineure == autre.mineure;
    }

    /** La ligne sans le troisième nombre : « 26.4 », « 1.21 ». */
    String ligne() {
        return this.majeure + "." + this.mineure;
    }

    @Override
    public int compareTo(VersionJeu autre) {
        if (this.majeure != autre.majeure) {
            return Integer.compare(this.majeure, autre.majeure);
        }
        if (this.mineure != autre.mineure) {
            return Integer.compare(this.mineure, autre.mineure);
        }
        return Integer.compare(this.troisieme, autre.troisieme);
    }

    @Override
    public String toString() {
        return this.texte;
    }
}
