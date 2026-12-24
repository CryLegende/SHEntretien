package org.Cry_Legende.sHEntretien;

import org.bukkit.Server;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GardeArretTest {

    /** Ce que fait le plugin quand il s'active, dans le chargeur de classes que le serveur ferme à l'arrêt. Rend de quoi arrêter la garde. */
    public static final class Plugin implements Function<Server, Runnable> {
        @Override
        public Runnable apply(Server serveur) {
            Logger muet = Logger.getAnonymousLogger();
            muet.setUseParentHandlers(false);
            GardeArret garde = new GardeArret(serveur, muet, 3600, 3600, Path.of("."));
            garde.demarrer();
            return garde::arreter;
        }
    }

    @Test
    @DisplayName("SHEntretien désactivé dès le début de l'arrêt, son jar fermé : la garde veille encore")
    @SuppressWarnings("unchecked")
    void laGardeSurvitAuPlugin() throws Exception {
        AtomicBoolean arret = new AtomicBoolean();
        Server serveur = (Server) Proxy.newProxyInstance(Server.class.getClassLoader(), new Class<?>[] {Server.class},
                (p, m, a) -> m.getName().equals("isStopping") ? arret.get() : null);
        ClassLoader sansNous = new ClassLoader(GardeArretTest.class.getClassLoader()) {
            @Override
            protected Class<?> loadClass(String nom, boolean lier) throws ClassNotFoundException {
                if (nom.startsWith("org.Cry_Legende.sHEntretien.")) {
                    throw new ClassNotFoundException(nom);
                }
                return super.loadClass(nom, lier);
            }
        };
        URL[] classes = {GardeArret.class.getProtectionDomain().getCodeSource().getLocation(),
                GardeArretTest.class.getProtectionDomain().getCodeSource().getLocation()};
        Runnable arreter;
        try (URLClassLoader plugin = new URLClassLoader("SHEntretien.jar", classes, sansNous)) {
            arreter = ((Function<Server, Runnable>) plugin.loadClass(Plugin.class.getName()).getConstructor().newInstance()).apply(serveur);
        }
        Thread garde = Thread.getAllStackTraces().keySet().stream().filter(t -> t.getName().equals(GardeArret.FIL)).findFirst().orElseThrow();
        arret.set(true);
        garde.join(3000); // elle regarde toutes les deux secondes
        assertTrue(garde.isAlive(), "morte au premier regard : un arrêt bloqué ne serait jamais coupé");
        arreter.run();
        garde.join(3000);
        assertFalse(garde.isAlive());
    }
}
