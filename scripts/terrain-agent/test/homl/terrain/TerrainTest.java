package homl.terrain;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarFile;

public final class TerrainTest {
    static final ArrayDeque<Runnable> pending = new ArrayDeque<>();
    static int frees;
    static void enqueue(Runnable task) { pending.add(task); }
    static void free(String heap, Integer allocation) {
        if (!heap.equals("water") || allocation != 7) throw new AssertionError();
        frees++;
    }

    public static void main(String[] args) throws Throwable {
        var lookup = MethodHandles.lookup();
        var free = lookup.findStatic(TerrainTest.class, "free", MethodType.methodType(void.class, String.class, Integer.class));
        var queue = lookup.findStatic(TerrainTest.class, "enqueue", MethodType.methodType(void.class, Runnable.class));
        TerrainHooks.release("water", 7, free, queue, true);
        assert pending.size() == 1 && frees == 0;
        pending.remove().run();
        assert frees == 1 && pending.isEmpty();
        TerrainHooks.release("water", 7, free, queue, false);
        assert frees == 2 && pending.isEmpty();
        assert !TerrainHooks.freshUniforms("Dynamic Transforms UBO", 3, 4);
        assert !TerrainHooks.freshUniforms("Chunk Sections UBO", 0, 4);
        assert !TerrainHooks.freshUniforms("Chunk Sections UBO", 7, 4);
        assert TerrainHooks.freshUniforms("Chunk Sections UBO", 4, 4);
        for (int count : new int[]{1, 2, 16383, 16384, 16385}) {
            int width = count >= 16384 ? 4 : 2;
            int bytes = count * 6 * width;
            var buf = ByteBuffer.allocateDirect(bytes + 32).order(ByteOrder.nativeOrder()).position(16);
            for (int quad = count - 1; quad >= 0; quad--) {
                for (int v : new int[]{0,1,2,2,3,0}) {
                    if (width == 2) buf.putShort((short) (quad * 4 + v));
                    else buf.putInt(quad * 4 + v);
                }
            }
            int pos = buf.position();
            assert TerrainHooks.checkIndices(buf, 16, bytes);
            assert buf.position() == pos;
            buf.putShort(16, (short) 3);
            assert !TerrainHooks.checkIndices(buf, 16, bytes);
            assert !TerrainHooks.checkIndices(buf, 16, bytes - 1);
        }
        assert TerrainHooks.drawInRange(280, 24, 28, 2, 6, 6, 6);
        assert !TerrainHooks.drawInRange(279, 24, 28, 2, 6, 6, 6);
        assert !TerrainHooks.drawInRange(280, 24, 28, 4, 6, 6, 6);
        assert !TerrainHooks.drawInRange(280, 24, 28, 2, 6, Integer.MAX_VALUE, 6);
        if (args.length == 1) {
            verify(Path.of(args[0]));
            System.setProperty("homl.terrain.detailed", "true");
            verify(Path.of(args[0]));
        }
        if (Boolean.getBoolean("homl.test.capture")) {
            Path report = Files.createTempFile("terrain-test-", ".log");
            System.setProperty("homl.terrain.log", report.toString());
            System.setProperty("homl.terrain.capture", "true");
            TerrainHooks.start("baseline");
            var stderr = new FileOutputStream(FileDescriptor.err);
            stderr.write("ignored text\nmesa_glthread test\nGALLIUM_THREAD test\n".getBytes());
            MesaLog.end();
            stderr.write("mesa_glthread restored\n".getBytes());
            String text = Files.readString(report);
            assert text.contains("driver mesa_glthread test") && text.contains("driver GALLIUM_THREAD test") : text;
            assert !text.contains("ignored") && !text.contains("restored");
            Files.delete(report);
        }
        System.out.println("Terrain tests passed");
    }

    private static void verify(Path client) throws Exception {
        Map<String, String> targets = Map.of("baseline", "", "fence", "release",
            "no-sort", "skippedResort", "ubo", "freshUniforms", "finish", "finished");
        try (var loader = new URLClassLoader(new URL[]{client.toUri().toURL()}, TerrainTest.class.getClassLoader());
             var jar = new JarFile(client.toFile())) {
            ClassFile cf = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(
                ClassHierarchyResolver.ofResourceParsing(loader).cached()));
            for (var mode : TerrainAgent.MODES) {
                var agent = new TerrainAgent(mode);
                Set<String> calls = new HashSet<>();
                for (String name : TerrainAgent.VANILLA.keySet()) {
                    byte[] raw = jar.getInputStream(jar.getJarEntry(name + ".class")).readAllBytes();
                    byte[] result = agent.transform(loader, name, null, null, raw);
                    if (result == null) continue;
                    raw[raw.length - 1] ^= 1;
                    assert agent.transform(loader, name, null, null, raw) == null;
                    var errors = cf.verify(result);
                    if (!errors.isEmpty()) throw new AssertionError(name + " " + errors);
                    for (var method : cf.parse(result).methods()) {
                        method.code().ifPresent(code -> code.forEach(e -> {
                            if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("homl/terrain/TerrainHooks"))
                                calls.add(i.name().stringValue());
                        }));
                    }
                }
                Set<String> expected = new HashSet<>(Set.of("present", "upload"));
                if (Boolean.getBoolean("homl.terrain.detailed")) expected.add("draw");
                if (!mode.equals("baseline")) expected.add(targets.get(mode));
                if (!calls.equals(expected)) throw new AssertionError(mode + " hooks " + calls);
                System.out.println("Verified " + mode + " " + calls);
            }
        }
    }
}
