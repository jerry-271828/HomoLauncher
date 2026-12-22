package homl.terrain;

import java.io.InputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;

/** Mesa writes option diagnostics to fd 2 before Log4j gets a chance to see them. */
final class MesaLog {
    private static int original = -1;
    private static MethodHandle dup2, close;
    private static InputStream input;

    private static MethodHandle function(Linker linker, String name, MemoryLayout... params) {
        return linker.downcallHandle(linker.defaultLookup().find(name).orElseThrow(),
            FunctionDescriptor.of(JAVA_INT, params));
    }

    static synchronized void begin() {
        if (original >= 0 || !Boolean.getBoolean("homl.terrain.capture")) return;
        int out = -1;
        try (Arena arena = Arena.ofConfined()) {
            Linker linker = Linker.nativeLinker();
            MethodHandle open = function(linker, "open", ADDRESS, JAVA_INT);
            MethodHandle dup = function(linker, "dup", JAVA_INT);
            dup2 = function(linker, "dup2", JAVA_INT, JAVA_INT);
            close = function(linker, "close", JAVA_INT);
            Path path = Files.createTempFile("homl-mesa-", ".tmp");
            try {
                input = Files.newInputStream(path);
                out = (int) open.invokeExact(arena.allocateFrom(path.toString()), 1); // O_WRONLY
            } finally {
                // Keep only descriptors. A crash must not leave raw stderr on disk.
                Files.deleteIfExists(path);
            }
            if (out < 0) throw new IllegalStateException("cannot open capture file");
            original = (int) dup.invokeExact(2);
            if (original < 0 || (int) dup2.invokeExact(out, 2) != 2)
                throw new IllegalStateException("cannot duplicate stderr");
            Thread.ofPlatform().daemon().name("homl-mesa-timeout").start(() -> {
                try { Thread.sleep(90_000); } catch (InterruptedException ignored) { }
                end();
            });
        } catch (Throwable failure) {
            TerrainHooks.log("native stderr capture unavailable " + failure);
            end();
        } finally {
            closeFd(out);
        }
    }

    private static void closeFd(int fd) {
        if (fd < 0) return;
        try { close.invoke(fd); } catch (Throwable e) { TerrainHooks.log("close failed " + e); }
    }

    static synchronized void end() {
        if (input == null) return;
        try {
            if (original >= 0 && (int) dup2.invokeExact(original, 2) != 2) {
                TerrainHooks.log("could not restore stderr");
                return;
            }
            closeFd(original);
            original = -1;
            try (InputStream captured = input) {
                input = null;
                byte[] bytes = captured.readNBytes(512 * 1024);
                String text = new String(bytes, StandardCharsets.UTF_8);
                TerrainHooks.log("startup stderr sample=" + bytes.length + " bytes");
                text.lines().filter(s -> s.contains("mesa_glthread") || s.contains("GALLIUM_THREAD"))
                    .limit(10).forEach(s -> TerrainHooks.log("driver " + s.substring(0, Math.min(256, s.length()))));
            }
        } catch (Throwable failure) {
            TerrainHooks.log("stderr capture failed " + failure);
        }
    }
}
