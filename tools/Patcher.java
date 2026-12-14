import java.nio.file.Files;
import java.nio.file.Path;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * patch <in.class> <out.class>: inserts SpoilerMemory.attach(this) before every RETURN of the constructor.
 * v48   <in.class> <out.class>: rewrites a class to version 48 (Java 1.4) and drops stack map frames.
 */
public class Patcher {
    public static void main(String[] args) throws Exception {
        ClassReader reader = new ClassReader(Files.readAllBytes(Path.of(args[1])));
        boolean patch = args[0].equals("patch");
        // COMPUTE_MAXS only: version 48 classes have no stack map frames.
        // For a patch, the reader keeps the stock constant pool, so only the new call adds entries.
        ClassWriter writer = patch ? new ClassWriter(reader, ClassWriter.COMPUTE_MAXS) : new ClassWriter(ClassWriter.COMPUTE_MAXS);
        if (patch) {
            reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
                public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                    MethodVisitor mv = super.visitMethod(access, name, desc, sig, ex);
                    if (!name.equals("<init>")) {
                        return mv;
                    }
                    return new MethodVisitor(Opcodes.ASM9, mv) {
                        public void visitInsn(int opcode) {
                            if (opcode == Opcodes.RETURN) {
                                super.visitVarInsn(Opcodes.ALOAD, 0);
                                super.visitMethodInsn(Opcodes.INVOKESTATIC, "mod/spoilermemory/SpoilerMemory",
                                        "attach", "(Ljava/lang/Object;)V", false);
                            }
                            super.visitInsn(opcode);
                        }
                    };
                }
            }, 0);
        } else {
            reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
                public void visit(int version, int access, String name, String sig, String sup, String[] itf) {
                    super.visit(Opcodes.V1_4, access, name, sig, sup, itf);
                }
            }, ClassReader.SKIP_FRAMES);
        }
        Files.write(Path.of(args[2]), writer.toByteArray());
    }
}
