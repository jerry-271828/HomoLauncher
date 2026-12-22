package homl.terrain;

import java.io.IOException;
import java.lang.invoke.MethodHandle;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/** Hot paths run on the render thread except for off-thread mesh disposal. */
public final class TerrainHooks {
    private static final boolean DETAILED = Boolean.getBoolean("homl.terrain.detailed");
    private static Path report;
    private static long lastFrame, longestFrame, slowFrames, draws, badDraws, uploads, maxPending;
    private static int frameUploads, peakUploads;
    private static long lastReport, frames, lastFrames, vertexBytes, indexBytes, indexChecks, badUploads;
    private static long deferred, retired, skipped, finishes, uniforms;
    private static final AtomicLong immediate = new AtomicLong();
    private static boolean seenVertex, seenIndex;

    static void start(String mode) {
        String path = System.getProperty("homl.terrain.log");
        if (path != null) {
            try {
                Path file = Path.of(path);
                Files.writeString(file, "HomoLauncher MC 26.2 | " + mode + " | " + Instant.now() + "\n");
                report = file;
            } catch (IOException | RuntimeException e) {
                System.err.println("[HOML] Cannot write terrain log " + e);
            }
        }
        log("detailed=" + DETAILED + " maxHeapMiB=" + Runtime.getRuntime().maxMemory() / 1048576
            + " window=" + System.getProperty("glfwstub.windowWidth") + "x" + System.getProperty("glfwstub.windowHeight"));
        log("java=" + Runtime.version() + " renderer=" + System.getenv("POJAV_RENDERER")
            + " mesa_glthread=" + System.getenv("mesa_glthread")
            + " GALLIUM_THREAD=" + System.getenv("GALLIUM_THREAD"));
        if (report != null) MesaLog.begin();
    }

    static synchronized void log(String text) {
        if (report != null) {
            try {
                Files.writeString(report, Instant.now() + " " + text + "\n", StandardOpenOption.APPEND);
                return;
            } catch (IOException | RuntimeException e) {
                report = null;
                System.err.println("[HOML] Terrain log unavailable " + e);
            }
        }
        System.err.println("[HOML] " + text);
    }

    public static void present(MethodHandle getString) {
        long now = System.nanoTime();
        if (DETAILED) GlAudit.checkError("present", frames);
        if (lastFrame != 0) {
            long elapsed = now - lastFrame;
            longestFrame = Math.max(longestFrame, elapsed);
            if (elapsed > 50_000_000L) slowFrames++;
        }
        lastFrame = now;
        peakUploads = Math.max(peakUploads, frameUploads);
        frameUploads = 0;
        if (++frames == 1) {
            MesaLog.end();
            try {
                log("GL_VENDOR=" + getString.invoke(0x1f00) + " GL_RENDERER=" + getString.invoke(0x1f01)
                    + " GL_VERSION=" + getString.invoke(0x1f02));
            } catch (Throwable e) {
                log("glGetString failed " + e);
            }
            log("log4j2.configurationFile=" + System.getProperty("log4j2.configurationFile")
                + " log4j.configurationFile=" + System.getProperty("log4j.configurationFile"));
            lastReport = now;
            lastFrames = frames;
        } else if (now - lastReport >= 3_000_000_000L) {
            double fps = (frames - lastFrames) * 1e9 / (now - lastReport);
            log(String.format(Locale.ROOT, "frame=%d fps=%.1f vertexBytes=%d indexBytes=%d indexChecks=%d"
                + " badUploads=%d deferred=%d retired=%d offThread=%d finish=%d skippedResort=%d freshUbo=%d",
                frames, fps, vertexBytes, indexBytes, indexChecks, badUploads,
                deferred, retired, immediate.get(), finishes, skipped, uniforms)
                + " uploads=" + uploads + " peakUploads=" + peakUploads + " maxPending=" + maxPending
                + " worstMs=" + longestFrame / 1_000_000 + " over50ms=" + slowFrames
                + (DETAILED ? " draws=" + draws + " badDraws=" + badDraws + GlAudit.summary() : ""));
            longestFrame = slowFrames = 0;
            peakUploads = 0;
            lastReport = now;
            lastFrames = frames;
        }
    }

    public static void release(Object allocator, Object allocation, MethodHandle free,
                               MethodHandle queue, boolean renderThread) throws Throwable {
        if (!renderThread) {
            // RenderSystem's queue is render-thread only. Preserve vanilla disposal on workers.
            immediate.incrementAndGet();
            free.invoke(allocator, allocation);
            return;
        }
        Runnable reclaim = () -> {
            try {
                free.invoke(allocator, allocation);
                retired++;
            } catch (RuntimeException | Error failure) {
                throw failure;
            } catch (Throwable failure) {
                throw new IllegalStateException("Cannot release terrain allocation", failure);
            }
        };
        queue.invoke(reclaim);
        deferred++;
        maxPending = Math.max(maxPending, deferred - retired);
    }

    public static void finished() { finishes++; }
    public static void skippedResort() { skipped++; }

    public static boolean freshUniforms(String label, int count, int capacity) {
        boolean renew = "Chunk Sections UBO".equals(label) && count > 0 && count <= capacity;
        if (renew) uniforms++;
        return renew;
    }

    public static void upload(int usage, long capacity, long offset, ByteBuffer buffer, long start, long size, int handle) {
        uploads++;
        frameUploads++;
        boolean index = (usage & 64) != 0;
        if (index) indexBytes += size;
        else vertexBytes += size;
        if (index ? !seenIndex : !seenVertex) {
            if (index) seenIndex = true;
            else seenVertex = true;
            log("first CPU staging " + (index ? "index" : "vertex")
                + " offset=" + offset + " size=" + size + " capacity=" + capacity);
        }
        if (offset < 0 || size < 0 || offset > capacity - size || start < 0 || start > buffer.limit() - size) {
            bad("range", offset, start, size);
            return;
        }
        if (index) {
            indexChecks++;
            if (!checkIndices(buffer, (int) start, (int) size)) bad("indices", offset, start, size);
        }
        if (DETAILED) GlAudit.compare(frames, index, handle, offset, buffer, (int) start, (int) size);
    }

    public static void draw(long vertexSize, long indexSize, int stride, int width, int base, int first, int count) {
        draws++;
        if (!drawInRange(vertexSize, indexSize, stride, width, base, first, count) && ++badDraws <= 16) {
            log("invalid chunk draw frame=" + frames + " vertexBytes=" + vertexSize + " indexBytes=" + indexSize
                + " stride=" + stride + " width=" + width + " base=" + base + " first=" + first + " count=" + count);
        }
    }

    static boolean drawInRange(long vertexSize, long indexSize, int stride, int width, int base, int first, int count) {
        return stride > 0 && (width == 2 || width == 4) && base >= 0 && first >= 0 && count >= 0 && count % 6 == 0
            && ((long) first + count) * width <= indexSize && (base + count / 6L * 4) * stride <= vertexSize;
    }

    private static void bad(String reason, long offset, long start, long size) {
        if (++badUploads <= 16) log("invalid " + reason + " frame=" + frames + " offset=" + offset
            + " source=" + start + " bytes=" + size);
    }

    // 26.2 MeshData.SortState writes 0 1 2 2 3 0 for each sorted quad. IndexType.least
    // switches at 65536 vertices (16384 quads). Absolute reads leave MC's cursor intact.
    static boolean checkIndices(ByteBuffer data, int start, int size) {
        if (size <= 0 || data.order() != ByteOrder.nativeOrder()) return false;
        int width = size >= 16384 * 24 ? 4 : 2;
        int stride = 6 * width;
        if (size % stride != 0 || (width == 2 && size / stride >= 16384)) return false;
        int max = (size / stride) * 4 - 4;
        for (int p = start; p < start + size; p += stride) {
            int base = read(data, p, width);
            if ((base & 3) != 0 || base < 0 || base > max ||
                read(data, p + width, width) != base + 1 ||
                read(data, p + width * 2, width) != base + 2 ||
                read(data, p + width * 3, width) != base + 2 ||
                read(data, p + width * 4, width) != base + 3 ||
                read(data, p + width * 5, width) != base) return false;
        }
        return true;
    }

    private static int read(ByteBuffer data, int position, int width) {
        return width == 2 ? Short.toUnsignedInt(data.getShort(position)) : data.getInt(position);
    }
}
