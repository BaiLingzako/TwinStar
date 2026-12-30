import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.impl.lib.classtweaker.api.ClassTweaker;
import net.fabricmc.loader.impl.lib.classtweaker.api.ClassTweakerReader;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

final class FabricClasspath {
    private static byte[] resource(String name) throws IOException {
        try (var in = FabricClasspath.class.getClassLoader().getResourceAsStream(name)) {
            if (in == null) throw new IOException("Missing Fabric classpath entry " + name);
            return in.readAllBytes();
        }
    }

    public static void main(String[] args) throws IOException {
        var rules = ClassTweaker.newInstance();
        ClassTweakerReader.create(rules).read(resource("fabric-transitive-access-wideners-v1.classtweaker"), "official");
        var root = Path.of(args[0]).toAbsolutePath().normalize();
        for (String target : rules.getTargets()) {
            String name = target.replace('.', '/') + ".class";
            var out = root.resolve(name).normalize();
            if (!out.startsWith(root)) throw new IOException("Invalid class name " + target);
            var source = new ClassReader(resource(name));
            var writer = new ClassWriter(source, 0);
            source.accept(rules.createClassVisitor(Opcodes.ASM9, writer, null), 0);
            Files.createDirectories(out.getParent());
            Files.write(out, writer.toByteArray());
        }
    }
}
