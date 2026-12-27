package org.Cry_Legende.sHEntretien;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.bukkit.Bukkit;

import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Function;

/**
 * Écoute de la console : les erreurs (ERROR, FATAL), les avertissements avec une exception et ceux des plugins surveillés
 * sont mis dans une file, et rien d'autre n'est fait sur le fil qui écrit. File pleine : la ligne est seulement comptée. Les
 * lignes du fil qui lit la file ne sont jamais retenues, sinon une erreur de l'alerte en ferait naître une autre.
 */
final class EcouteConsole extends AbstractAppender {

    private static final String NOM = "SHEntretien-pannes";
    /** Caractères gardés d'une ligne : un message en montre 200, et des milliers de lignes peuvent attendre dans la file. */
    static final int LIGNE_MAX = 4000;

    private final BlockingQueue<LigneConsole> file;
    private final LongAdder lues = new LongAdder();
    private final LongAdder perdues = new LongAdder();
    private final long filLecteur;
    /** Débuts de noms des plugins dont tous les avertissements comptent. */
    private volatile String[] surveilles;
    private boolean posee;
    /** L'état du serveur au moment d'une ligne ; appelé sur le fil qui l'écrit. */
    private volatile Function<Throwable, Ecarts.Moment> moment = erreur -> Ecarts.Moment.ORDINAIRE;

    EcouteConsole(BlockingQueue<LigneConsole> file, long filLecteur, List<String> surveilles) {
        super(NOM, null, null, true, Property.EMPTY_ARRAY);
        this.file = file;
        this.filLecteur = filLecteur;
        surveiller(surveilles);
        start();
    }

    void observer(Function<Throwable, Ecarts.Moment> lecture) {
        this.moment = lecture;
    }

    void surveiller(List<String> debuts) {
        this.surveilles = debuts.toArray(new String[0]);
    }

    /** Pose l'écoute sur le journal racine. */
    synchronized void poser() {
        posee = true;
        maintenir();
    }

    /** Remet l'écoute si une configuration de log4j relue l'a retirée. */
    synchronized void maintenir() {
        LoggerConfig racine = racine();
        if (posee && racine.getAppenders().get(NOM) != this) {
            // tout ce qui est sous WARN s'arrête à la comparaison de niveau de log4j, sans appeler append
            racine.addAppender(this, Level.WARN, null);
        }
    }

    /** Retire l'écoute. Elle n'est pas arrêtée : une ligne en train de s'écrire peut encore l'appeler. */
    synchronized void retirer() {
        posee = false;
        racine().removeAppender(NOM);
    }

    private static LoggerConfig racine() {
        return ((LoggerContext) LogManager.getContext(Bukkit.class.getClassLoader(), false)).getConfiguration().getRootLogger();
    }

    @Override
    public void append(LogEvent e) {
        Throwable erreur = e.getThrown();
        String journal = e.getLoggerName() == null ? "" : e.getLoggerName();
        if (!e.getLevel().isMoreSpecificThan(Level.ERROR) && erreur == null && !surveille(journal)
                || e.getThreadId() == filLecteur || GardeArret.FIL.equals(e.getThreadName())) {
            return;
        }
        lues.increment();
        // le texte est pris tout de suite : log4j réutilise ses événements d'une ligne à l'autre
        String texte = e.getMessage().getFormattedMessage();
        if (!file.offer(new LigneConsole(e.getThreadName(), e.getLevel().name(), journal, texte == null ? "" : LecteurPannes.couper(texte, LIGNE_MAX), erreur, moment.apply(erreur)))) {
            perdues.increment();
        }
    }

    private boolean surveille(String journal) {
        for (String debut : surveilles) {
            if (journal.startsWith(debut)) {
                return true;
            }
        }
        return false;
    }

    /** Lignes retenues depuis la pose. */
    long lues() {
        return lues.sum();
    }

    /** Lignes que la file pleine n'a pas prises. */
    long perdues() {
        return perdues.sum();
    }
}
