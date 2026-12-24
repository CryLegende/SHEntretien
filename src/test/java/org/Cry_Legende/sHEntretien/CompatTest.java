package org.Cry_Legende.sHEntretien;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationElement;
import java.lang.classfile.ClassFile;
import java.lang.classfile.attribute.RuntimeVisibleAnnotationsAttribute;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompatTest {

    private static final ClassDesc PARTICULE = ClassDesc.of("org.bukkit.Particle"), MONDE = ClassDesc.of("org.bukkit.World"),
            CHEZ_NOUS = ClassDesc.of("org.Cry_Legende.sHEssai.Jeu"), ABSENT = ClassDesc.of("com.Acrobot.ChestShop.Vente"),
            VOISIN = ClassDesc.of("org.Cry_Legende.sHVoisin.Api");
    private static final MethodTypeDesc RIEN = MethodTypeDesc.of(ConstantDescs.CD_void);

    @TempDir
    Path dossier;

    private Path jar(String nom, Map<String, byte[]> classes) throws IOException {
        Path jar = dossier.resolve(nom);
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(jar))) {
            for (Map.Entry<String, byte[]> c : classes.entrySet()) {
                z.putNextEntry(new ZipEntry(c.getKey() + ".class"));
                z.write(c.getValue());
                z.closeEntry();
            }
        }
        return jar;
    }

    /** Le jeu d'essai : Particle.NEIGE, World.jouer(), World.vieux() annoncé comme retiré. */
    private static final Map<String, byte[]> JEU = Map.of(
            "org/bukkit/Particle", ClassFile.of().build(PARTICULE, c -> c.withField("NEIGE", PARTICULE, ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC)),
            "org/bukkit/World", ClassFile.of().build(MONDE, c -> c.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_INTERFACE | ClassFile.ACC_ABSTRACT)
                    .withMethod("jouer", RIEN, ClassFile.ACC_PUBLIC | ClassFile.ACC_ABSTRACT, m -> { })
                    .withMethod("vieux", RIEN, ClassFile.ACC_PUBLIC | ClassFile.ACC_ABSTRACT, m -> m.with(RuntimeVisibleAnnotationsAttribute.of(
                            Annotation.of(ClassDesc.of("java.lang.Deprecated"), AnnotationElement.ofBoolean("forRemoval", true)))))));

    private Compat.Rapport analyser(byte[] jeu, Map<String, byte[]> voisin) throws IOException {
        Path notre = jar("SHEssai.jar", Map.of("org/Cry_Legende/sHEssai/Jeu", jeu)), autre = jar("SHVoisin.jar", voisin);
        return Compat.analyser("26.5", List.of(new Compat.Cible("SHEssai", "1.0", notre, "org/Cry_Legende/sHEssai/")), List.of(notre, autre), chemin -> {
            byte[] o = JEU.get(chemin.replace(".class", ""));
            return o == null ? ClassLoader.getSystemResourceAsStream(chemin) : new ByteArrayInputStream(o);
        }, (plugin, chemin, octets) -> octets);
    }

    private static byte[] jeu(java.util.function.Consumer<java.lang.classfile.CodeBuilder> code) {
        return ClassFile.of().build(CHEZ_NOUS, c -> c.withMethodBody("tour", MethodTypeDesc.of(ConstantDescs.CD_void, MONDE), ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, b -> {
            code.accept(b);
            b.return_();
        }));
    }

    @Test
    void toutExisteRienASignaler() throws IOException {
        Compat.Rapport r = analyser(jeu(b -> b.getstatic(PARTICULE, "NEIGE", PARTICULE).pop().aload(0).invokeinterface(MONDE, "jouer", RIEN)
                .aload(0).invokeinterface(MONDE, "toString", MethodTypeDesc.of(ConstantDescs.CD_String)).pop()), Map.of());
        assertEquals(List.of(), r.absents());
        assertEquals(List.of(), r.bientot());
    }

    @Test
    void uneParticuleDisparueEstDiteAvecSonEndroit() throws IOException {
        Compat.Rapport r = analyser(jeu(b -> b.getstatic(PARTICULE, "ITEM_SNOWBALL", PARTICULE).pop()), Map.of());
        assertEquals(List.of(new Compat.Manque("SHEssai", "1.0", "Particle.ITEM_SNOWBALL", "Jeu.tour")), r.absents());
    }

    @Test
    void unAppelQueLePluginProtegeDejaNEstPasUnDefaut() throws IOException {
        Compat.Rapport r = analyser(jeu(b -> b.trying(essai -> essai.getstatic(PARTICULE, "ITEM_SNOWBALL", PARTICULE).pop(),
                prise -> prise.catching(ClassDesc.of("java.lang.NoSuchFieldError"), suite -> suite.pop()))
                .getstatic(PARTICULE, "ITEM_SLIME", PARTICULE).pop()), Map.of());
        assertEquals(List.of("Particle.ITEM_SLIME"), r.absents().stream().map(Compat.Manque::quoi).toList());
    }

    @Test
    void laVieilleCopieDUneBibliothequeDansUnAutrePluginNeComptePas() throws IOException {
        byte[] vieille = ClassFile.of().build(PARTICULE, c -> c.withField("ITEM_SNOWBALL", PARTICULE, ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC));
        assertEquals(List.of(), analyser(jeu(b -> b.getstatic(PARTICULE, "NEIGE", PARTICULE).pop()), Map.of("org/bukkit/Particle", vieille)).absents());
    }

    @Test
    void uneMethodeAnnonceeCommeRetireeEstAPrevoir() throws IOException {
        Compat.Rapport r = analyser(jeu(b -> b.aload(0).invokeinterface(MONDE, "vieux", RIEN)), Map.of());
        assertEquals(List.of(), r.absents());
        assertEquals("World.vieux()", r.bientot().getFirst().quoi());
    }

    @Test
    void unPluginPasInstalleNEstPasUnDefautMaisUnVoisinChangeEnEstUn() throws IOException {
        assertEquals(List.of(), analyser(jeu(b -> b.invokestatic(ABSENT, "vendre", RIEN)), Map.of()).absents());
        byte[] voisin = ClassFile.of().build(VOISIN, c -> c.withMethodBody("lire", RIEN, ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, b -> b.return_()));
        List<Compat.Manque> m = analyser(jeu(b -> b.invokestatic(VOISIN, "lire", RIEN).invokestatic(VOISIN, "ecrire", RIEN)), Map.of("org/Cry_Legende/sHVoisin/Api", voisin)).absents();
        assertEquals(1, m.size(), m.toString());
        assertEquals("Api.ecrire()", m.getFirst().quoi());
    }

    @Test
    void unRechargementEstReconnuEtSesLignesAussi() {
        assertEquals("shcasino", RelaisReglages.rechargee("/shcasino reload"));
        assertEquals("shlogs", RelaisReglages.rechargee("/shlogs:shlogs reload"));
        assertEquals("shtweaks", RelaisReglages.rechargee("/shtweaks module reload crops"));
        assertEquals(null, RelaisReglages.rechargee("/shcasino caisse 5"));
        assertTrue(RelaisReglages.concerne("shcasino", "SHCasino"));
        assertTrue(RelaisReglages.concerne("koth", "SHKoth"));
        assertEquals(false, RelaisReglages.concerne("shcasino", "SHCrates"));
    }
}
