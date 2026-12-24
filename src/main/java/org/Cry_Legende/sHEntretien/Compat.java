package org.Cry_Legende.sHEntretien;

import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationElement;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.AttributedElement;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.FieldModel;
import java.lang.classfile.Label;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.BranchInstruction;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.ExceptionCatch;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LabelTarget;
import java.lang.classfile.instruction.LoadInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.classfile.instruction.StoreInstruction;
import java.lang.classfile.instruction.ThrowInstruction;
import java.lang.constant.DirectMethodHandleDesc;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Ce que nos plugins appellent dans le jeu existe-t-il encore dans cette version du serveur ? Le code compilé de chaque plugin est
 * lu et chaque appel cherché dans les classes du serveur et des autres plugins. Aucune classe n'est chargée ni lancée.
 *
 * <p>Un appel qui n'existe plus ne plante qu'au moment où il est fait, parfois des semaines après une mise à jour (un évènement,
 * un objet rare) : cette lecture le dit tout de suite, avec l'endroit. Elle dit aussi ce que l'API annonce comme retiré bientôt.
 */
final class Compat {

    /** Un plugin à vérifier : son jar, et la première partie du nom de ses classes ({@code org/Cry_Legende/sHMenu/}). */
    record Cible(String nom, String version, Path jar, String paquet) {
    }

    /** Un appel sans réponse : ce qui manque, et l'endroit du plugin qui l'appelle. */
    record Manque(String plugin, String version, String quoi, String ou) {
    }

    /** @param illisibles les jars qui ne s'ouvrent pas : le reste est lu quand même */
    record Rapport(String jeu, int plugins, int appels, List<Manque> absents, List<Manque> bientot, List<String> illisibles, long millis) {
    }

    /** Les octets d'une classe du serveur ou du JDK, null si elle n'existe pas. */
    @FunctionalInterface
    interface Serveur {
        InputStream ouvrir(String chemin) throws IOException;
    }

    /** Réécriture que le serveur applique aux classes d'un plugin quand il les charge (anciens noms remis à jour). */
    @FunctionalInterface
    interface Reecriture {
        byte[] appliquer(String plugin, String chemin, byte[] octets);
    }

    private static final Pattern DU_JEU = Pattern.compile("^(org/bukkit|io/papermc|com/destroystokyo|org/spigotmc|net/minecraft|com/mojang|net/kyori|net/md_5)/");
    private static final Pattern NOM_DU_JEU = Pattern.compile("(net\\.minecraft|org\\.bukkit\\.craftbukkit)\\.[\\w.$]*[A-Z][\\w$]*");
    /** Ce qu'un « catch » doit nommer pour couvrir une classe, une méthode ou un champ disparus. */
    private static final Set<String> PROTEGE = Set.of("java/lang/Throwable", "java/lang/Error", "java/lang/LinkageError", "java/lang/IncompatibleClassChangeError",
            "java/lang/NoSuchMethodError", "java/lang/NoSuchFieldError", "java/lang/NoClassDefFoundError");
    /** Méthodes que le serveur ajoute lui-même aux classes d'un plugin pour remettre à jour un ancien nom. */
    private static final String AJOUTEE_PAR_LE_SERVEUR = "BUKKIT_CUSTOM_METHOD_";
    /** Bibliothèques embarquées, code propre à une vieille version, et moitié d'un plugin faite pour le proxy. */
    private static final Pattern EMBARQUE = Pattern.compile("/(libs?|shaded|commandapi|velocity)/|NMS_|_R\\d");

    private static final class Classe {
        String parente;
        List<String> interfaces = List.of();
        final Set<String> membres = new HashSet<>();
        final Set<String> bientot = new HashSet<>();
        boolean toutBientot;
    }

    private final Serveur serveur;
    private final Reecriture reecriture;
    /** Le jar de plugin qui contient chaque classe, pour les appels d'un plugin à un autre. */
    private final Map<String, Path> chezLesPlugins = new HashMap<>();
    private final Set<String> paquetsPresents = new HashSet<>();
    private final Map<String, Classe> lues = new HashMap<>();
    private final Map<Path, ZipFile> ouverts = new HashMap<>();
    private int appels;

    private Compat(Serveur serveur, Reecriture reecriture) {
        this.serveur = serveur;
        this.reecriture = reecriture;
    }

    /**
     * Lit le code des plugins {@code cibles}. À appeler hors des fils du jeu.
     *
     * @param tous les jars de tous les plugins installés : une classe d'un plugin absent n'est pas un défaut, c'est un lien facultatif
     */
    static Rapport analyser(String jeu, List<Cible> cibles, Collection<Path> tous, Serveur serveur, Reecriture reecriture) throws IOException {
        long debut = System.nanoTime();
        Compat c = new Compat(serveur, reecriture);
        Map<String, Manque> absents = new TreeMap<>(), bientot = new TreeMap<>();
        Set<String> illisibles = new TreeSet<>();
        try {
            for (Path jar : tous) {
                try {
                    c.ranger(jar);
                } catch (IOException e) {
                    illisibles.add(jar.getFileName().toString());
                }
            }
            for (Cible cible : cibles) {
                try {
                    c.examiner(cible, absents, bientot);
                } catch (IOException e) {
                    illisibles.add(cible.jar().getFileName().toString());
                }
            }
        } finally {
            for (ZipFile z : c.ouverts.values()) {
                z.close();
            }
        }
        return new Rapport(jeu, cibles.size(), c.appels, List.copyOf(absents.values()), List.copyOf(bientot.values()),
                List.copyOf(illisibles), (System.nanoTime() - debut) / 1_000_000L);
    }

    private ZipFile ouvrir(Path jar) throws IOException {
        ZipFile z = ouverts.get(jar);
        if (z == null) {
            z = new ZipFile(jar.toFile());
            ouverts.put(jar, z);
        }
        return z;
    }

    private void ranger(Path jar) throws IOException {
        ouvrir(jar).stream().map(ZipEntry::getName).filter(n -> n.endsWith(".class") && !n.startsWith("META-INF/")).forEach(n -> {
            chezLesPlugins.putIfAbsent(n.substring(0, n.length() - 6), jar);
            paquetsPresents.add(debutDePaquet(n));
        });
    }

    /** Le début du nom de toutes les classes d'un plugin, d'après sa classe principale : {@code org/Cry_Legende/sHMenu/}. */
    static String paquetDe(String principale) {
        String nom = principale.replace('.', '/');
        return nom.indexOf('/') < 0 ? "" : debutDePaquet(nom) + "/";
    }

    /** Les trois premiers mots d'un nom de classe : assez pour reconnaître un plugin. */
    private static String debutDePaquet(String nom) {
        int fin = -1;
        for (int i = 0; i < 3; i++) {
            int suivant = nom.indexOf('/', fin + 1);
            if (suivant < 0) {
                break;
            }
            fin = suivant;
        }
        return fin < 0 ? nom : nom.substring(0, fin);
    }

    private static byte[] octets(ZipFile z, String nom) throws IOException {
        ZipEntry e = z.getEntry(nom);
        if (e == null) {
            return null;
        }
        try (InputStream in = z.getInputStream(e)) {
            return in.readAllBytes();
        }
    }

    private void examiner(Cible cible, Map<String, Manque> absents, Map<String, Manque> bientot) throws IOException {
        ZipFile z = ouvrir(cible.jar());
        for (ZipEntry e : z.stream().filter(x -> x.getName().startsWith(cible.paquet()) && x.getName().endsWith(".class")
                && !EMBARQUE.matcher(x.getName()).find()).toList()) {
            ClassModel cm;
            try {
                cm = ClassFile.of().parse(reecriture.appliquer(cible.nom(), e.getName(), octets(z, e.getName())));
            } catch (IllegalArgumentException x) {
                continue;
            }
            String simple = e.getName().substring(e.getName().lastIndexOf('/') + 1, e.getName().length() - 6);
            for (MethodModel m : cm.methods()) {
                String ou = simple + "." + m.methodName().stringValue();
                if (m.code().isEmpty()) {
                    continue;
                }
                Set<Label> passees = new HashSet<>();
                List<ExceptionCatch> gardes = gardes(m.code().get());
                for (CodeElement ce : m.code().get()) {
                    if (ce instanceof LabelTarget l) {
                        passees.add(l.label());
                    }
                    // le plugin a prévu que l'appel puisse manquer : il l'entoure d'un « catch »
                    if (gardes.stream().anyMatch(g -> passees.contains(g.tryStart()) && !passees.contains(g.tryEnd()))) {
                        continue;
                    }
                    switch (ce) {
                        case InvokeInstruction i -> voir(cible, i.owner().asInternalName(), i.name().stringValue() + i.type().stringValue(), ou, absents, bientot);
                        case FieldInstruction f -> voir(cible, f.owner().asInternalName(), f.name().stringValue() + ":" + f.type().stringValue(), ou, absents, bientot);
                        case InvokeDynamicInstruction d -> {
                            for (Object a : d.bootstrapArgs()) {
                                if (a instanceof DirectMethodHandleDesc h && h.owner().descriptorString().startsWith("L") && h.lookupDescriptor().startsWith("(")) {
                                    String o = h.owner().descriptorString();
                                    voir(cible, o.substring(1, o.length() - 1), h.methodName() + h.lookupDescriptor(), ou, absents, bientot);
                                }
                            }
                        }
                        case ConstantInstruction k when k.constantValue() instanceof String s && NOM_DU_JEU.matcher(s).matches() -> {
                            if (classe(s.replace('.', '/')) == null) {
                                noter(absents, cible, s, ou);
                            }
                        }
                        default -> {
                        }
                    }
                }
            }
        }
    }

    /**
     * Les « catch » qui protègent vraiment d'un appel disparu. « finally », « synchronized » et « try (ressource) » attrapent aussi
     * l'erreur, mais pour la relancer telle quelle : l'appel plante quand même.
     */
    private static List<ExceptionCatch> gardes(CodeModel code) {
        List<ExceptionCatch> nommes = code.exceptionHandlers().stream()
                .filter(g -> g.catchType().isPresent() && PROTEGE.contains(g.catchType().get().asInternalName())).toList();
        if (nommes.isEmpty()) {
            return nommes;
        }
        Set<Label> relancent = new HashSet<>(), passees = new HashSet<>(), sauts = new HashSet<>();
        Map<Label, Integer> ouverts = new HashMap<>(); // le « catch » en cours de lecture, et la variable où il a rangé l'erreur
        int chargee = -1;
        for (CodeElement e : code) {
            switch (e) {
                case LabelTarget l -> {
                    passees.add(l.label());
                    sauts.remove(l.label());
                    if (nommes.stream().anyMatch(g -> g.handler().equals(l.label()))) {
                        ouverts.put(l.label(), -1);
                    }
                    continue;
                }
                case StoreInstruction s -> ouverts.replaceAll((label, place) -> place < 0 ? s.slot() : place);
                case BranchInstruction b when !ouverts.isEmpty() && !passees.contains(b.target()) -> sauts.add(b.target());
                case ThrowInstruction t -> {
                    // un saut par-dessus ce « throw » : l'erreur n'est relancée que dans certains cas
                    int variable = sauts.isEmpty() ? chargee : -1;
                    ouverts.forEach((label, place) -> {
                        if (place >= 0 && place == variable) {
                            relancent.add(label);
                        }
                    });
                    ouverts.clear();
                    sauts.clear();
                }
                case ReturnInstruction r -> {
                    ouverts.clear();
                    sauts.clear();
                }
                default -> {
                }
            }
            if (e instanceof java.lang.classfile.Instruction) {
                chargee = e instanceof LoadInstruction l ? l.slot() : -1;
            }
        }
        return nommes.stream().filter(g -> !relancent.contains(g.handler())).toList();
    }

    private void voir(Cible cible, String proprietaire, String membre, String ou, Map<String, Manque> absents, Map<String, Manque> bientot) throws IOException {
        if (proprietaire.startsWith("[") || proprietaire.startsWith("java/lang/invoke/") || membre.startsWith(AJOUTEE_PAR_LE_SERVEUR)) {
            return;
        }
        appels++;
        Classe c = classe(proprietaire);
        if (c == null) {
            // la classe d'un plugin qui n'est pas installé : un lien facultatif, pas un défaut
            if (DU_JEU.matcher(proprietaire).find() || paquetsPresents.contains(debutDePaquet(proprietaire))) {
                noter(absents, cible, lisible(proprietaire), ou);
            }
            return;
        }
        Classe porteuse = porteuse(proprietaire, membre, new HashSet<>());
        if (porteuse == null) {
            noter(absents, cible, lisible(proprietaire) + "." + court(membre), ou);
        } else if ((porteuse.bientot.contains(membre) || c.toutBientot) && !proprietaire.startsWith(cible.paquet())) {
            noter(bientot, cible, lisible(proprietaire) + "." + court(membre), ou);
        }
    }

    private static final Classe INCONNUE = new Classe();

    /** La classe qui déclare ce membre, en remontant les parentes ; null s'il n'existe nulle part. */
    private Classe porteuse(String nom, String membre, Set<String> vues) throws IOException {
        if (!vues.add(nom)) {
            return null;
        }
        Classe c = classe(nom);
        if (c == null) {
            return INCONNUE; // une parente qu'on ne sait pas lire : le doute ne fait pas une alerte
        }
        if (c.membres.contains(membre)) {
            return c;
        }
        List<String> parentes = new ArrayList<>(c.interfaces);
        parentes.add(c.parente == null ? "java/lang/Object" : c.parente);
        for (String p : parentes) {
            Classe r = p.equals(nom) ? null : porteuse(p, membre, vues);
            if (r != null) {
                return r;
            }
        }
        return null;
    }

    private Classe classe(String nom) throws IOException {
        if (lues.containsKey(nom)) {
            return lues.get(nom);
        }
        // le serveur d'abord, comme au chargement : un plugin peut embarquer une vieille copie d'une bibliothèque du jeu
        byte[] octets;
        try (InputStream in = serveur.ouvrir(nom + ".class")) {
            octets = in == null ? null : in.readAllBytes();
        }
        Path jar = octets == null ? chezLesPlugins.get(nom) : null;
        if (jar != null) {
            octets = octets(ouvrir(jar), nom + ".class");
        }
        Classe c = octets == null ? null : lire(octets);
        lues.put(nom, c);
        return c;
    }

    private static Classe lire(byte[] octets) {
        ClassModel cm = ClassFile.of().parse(octets);
        Classe c = new Classe();
        c.parente = cm.superclass().map(s -> s.asInternalName()).orElse(null);
        c.interfaces = cm.interfaces().stream().map(i -> i.asInternalName()).toList();
        c.toutBientot = retire(cm);
        for (MethodModel m : cm.methods()) {
            ajouter(c, m, m.methodName().stringValue() + m.methodType().stringValue());
        }
        for (FieldModel f : cm.fields()) {
            ajouter(c, f, f.fieldName().stringValue() + ":" + f.fieldType().stringValue());
        }
        return c;
    }

    private static void ajouter(Classe c, AttributedElement e, String membre) {
        c.membres.add(membre);
        if (retire(e)) {
            c.bientot.add(membre);
        }
    }

    /** Annoncé comme retiré : {@code @Deprecated(forRemoval = true)}. */
    private static boolean retire(AttributedElement e) {
        return e.findAttribute(Attributes.runtimeVisibleAnnotations()).map(a -> {
            for (Annotation an : a.annotations()) {
                if (an.className().stringValue().equals("Ljava/lang/Deprecated;")) {
                    for (AnnotationElement el : an.elements()) {
                        if (el.name().stringValue().equals("forRemoval") && el.value() instanceof AnnotationValue.OfBoolean b && b.booleanValue()) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }).orElse(false);
    }

    private static void noter(Map<String, Manque> ou, Cible cible, String quoi, String endroit) {
        ou.putIfAbsent(cible.nom() + " " + quoi, new Manque(cible.nom(), cible.version(), quoi, endroit));
    }

    private static String lisible(String classe) {
        return classe.substring(classe.lastIndexOf('/') + 1).replace('$', '.');
    }

    /** {@code spawn(IDD)V} et {@code CHAMP:Lx;} sans leurs types, illisibles pour qui n'écrit pas de code. */
    private static String court(String membre) {
        int fin = membre.indexOf('(') >= 0 ? membre.indexOf('(') : membre.indexOf(':');
        return membre.substring(0, fin) + (membre.indexOf('(') >= 0 ? "()" : "");
    }
}
