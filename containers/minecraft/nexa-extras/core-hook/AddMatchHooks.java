import java.nio.file.Path;
import java.nio.file.Files;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;
import org.objectweb.asm.*;

class AddMatchHooks {
    private static final String ROOT = "ru/yourserver/events/";
    private static final String DESERT = ROOT + "desertbr/DesertBrGame";
    private static final String BLOOD = ROOT + "bloodmoon/BloodMoonGame";
    private static final String EVENT = ROOT + "MatchWonEvent";

    public static void main(String[] args) throws Exception {
        try (var input = new JarFile(args[0]);
             var output = new JarOutputStream(Files.newOutputStream(Path.of(args[1])))) {
            var entries = input.entries();
            int classes = 0;
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                String name = entry.getName();
                if (name.equals(EVENT + ".class")) throw new IllegalArgumentException("Already patched");
                output.putNextEntry(new ZipEntry(name));
                try (var stream = input.getInputStream(entry)) {
                    byte[] data = stream.readAllBytes();
                    if (name.equals(DESERT + ".class") || name.equals(BLOOD + ".class")) {
                        data = patch(data, name.equals(DESERT + ".class"));
                        classes++;
                    }
                    output.write(data);
                }
                output.closeEntry();
            }
            if (classes != 2) throw new IllegalArgumentException("Missing game class");
            output.putNextEntry(new ZipEntry(EVENT + ".class"));
            Files.copy(Path.of(args[2]), output);
            output.closeEntry();
        }
    }

    private static byte[] patch(byte[] data, boolean desert) {
        var reader = new ClassReader(data);
        var writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        int[] hooks = {0};
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override public MethodVisitor visitMethod(int access, String name, String descriptor,
                String signature, String[] exceptions) {
                var delegate = super.visitMethod(access, name, descriptor, signature, exceptions);
                if (!(desert ? "checkWinner" : "win").equals(name) || !descriptor.equals("()V")) return delegate;
                return new MethodVisitor(Opcodes.ASM9, delegate) {
                    @Override public void visitMethodInsn(int opcode, String owner, String method, String desc, boolean itf) {
                        super.visitMethodInsn(opcode, owner, method, desc, itf);
                        if (!owner.equals("org/bukkit/Bukkit") || !method.equals("broadcast")
                            || !desc.equals("(Lnet/kyori/adventure/text/Component;)I")) return;
                        super.visitLdcInsn(desert ? "desert" : "blood");
                        super.visitVarInsn(Opcodes.ALOAD, 0);
                        super.visitFieldInsn(Opcodes.GETFIELD, reader.getClassName(), "players", "Ljava/util/Set;");
                        super.visitMethodInsn(Opcodes.INVOKESTATIC, EVENT, "publish",
                            "(Ljava/lang/String;Ljava/util/Collection;)V", false);
                        hooks[0]++;
                    }
                };
            }
        }, 0);
        if (hooks[0] != 1) throw new IllegalArgumentException("Expected one victory broadcast in " + reader.getClassName());
        return writer.toByteArray();
    }
}
