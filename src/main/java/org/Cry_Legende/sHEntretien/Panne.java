package org.Cry_Legende.sHEntretien;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/** Une erreur de la console déjà vue, telle que la mémoire la garde (pannes.yml). Ne se lit et ne se change que dans {@link Pannes}. */
final class Panne {

    /** Numéro donné au staff (/shentretien pannes voir 12) : il ne change jamais. */
    final int numero;
    final String cle;
    final long premiere;
    String plugin;
    String version;
    /** Nom court de l'exception, vide sans exception. */
    String exception;
    String ligne;
    String endroit;
    List<String> pile;
    long derniere;
    long nombre;
    /** Déjà dite au staff, ou apprise à la mise en route : elle ne sera plus signalée. */
    boolean dite;
    /** Le staff ne veut plus en entendre parler. */
    boolean ignoree;
    /** Pourquoi elle reste sans carte ({@link Ecarts}), vide pour une erreur à signaler. */
    String ecartee = "";
    /** Les dernières minutes où elle est arrivée, pour une erreur passagère ; ne survit pas à un redémarrage. */
    final Deque<Long> passages = new ArrayDeque<>();
    /** Version du plugin quand elle a été dite (ou apprise). */
    String versionDite = "";
    /** Pourquoi une erreur déjà dite est à redire : « version », « silence », vide pour une erreur jamais vue. */
    String revient = "";
    /** L'ancienne version, ou le nombre de jours sans elle. */
    String revientDe = "";

    Panne(int numero, String cle, long premiere) {
        this.numero = numero;
        this.cle = cle;
        this.premiere = premiere;
    }

    Panne copie() {
        Panne p = new Panne(numero, cle, premiere);
        p.plugin = plugin;
        p.version = version;
        p.exception = exception;
        p.ligne = ligne;
        p.endroit = endroit;
        p.pile = pile;
        p.derniere = derniere;
        p.nombre = nombre;
        p.dite = dite;
        p.ignoree = ignoree;
        p.ecartee = ecartee;
        p.versionDite = versionDite;
        p.revient = revient;
        p.revientDe = revientDe;
        return p;
    }

    /** « SHGuide 2.5.0 », ou le nom seul sans version connue. */
    String nom() {
        return version.isEmpty() ? plugin : plugin + " " + version;
    }
}
