package homl.terrain;

import java.nio.ByteBuffer;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL31C;

/** Optional, synchronous evidence gathering. Keep errors and readbacks out of normal play. */
final class GlAudit {
    private static final int TARGET = GL31C.GL_COPY_READ_BUFFER;
    private static final ByteBuffer sample = ByteBuffer.allocateDirect(1024);
    private static long nextIndex, nextVertex, checked, mismatches, errors;
    private static boolean disabled;

    static String summary() {
        return " glErrors=" + errors + " readbacks=" + checked + " mismatches=" + mismatches;
    }

    static void checkError(String stage, long frame) {
        int error = GL11C.glGetError();
        if (error != 0 && ++errors <= 24)
            TerrainHooks.log("frame=" + frame + " stage=" + stage + " GL error 0x" + Integer.toHexString(error));
    }

    static void compare(long frame, boolean index, int handle, long dest, ByteBuffer buffer, int start, int size) {
        if (disabled || frame < (index ? nextIndex : nextVertex) || size == 0) return;
        if (index) nextIndex = frame + 30;
        else nextVertex = frame + 30;
        try {
            if (!"openglv4".equals(System.getenv("POJAV_RENDERER")) || !GL.getCapabilities().OpenGL31
                    || GL.getCapabilities().glGetBufferSubData == 0) {
                disabled = true;
                TerrainHooks.log("GL readback not supported by active renderer");
                return;
            }
            // Alternate between the beginning and end of the upload. A dedicated
            // copy target avoids changing the VAO's index and vertex bindings.
            int length = Math.min(sample.capacity(), size);
            int skip = (checked / 2 % 2 == 0) ? 0 : size - length;
            ByteBuffer source = buffer.slice(start + skip, length);
            sample.clear().limit(length);
            checkError("before-readback", frame);
            int previous = GL11C.glGetInteger(TARGET);
            try {
                GL15C.glBindBuffer(TARGET, handle);
                GL15C.glGetBufferSubData(TARGET, dest + skip, sample);
            } finally {
                GL15C.glBindBuffer(TARGET, previous);
            }
            int error = GL11C.glGetError();
            if (error != 0) {
                errors++;
                disabled = true;
                TerrainHooks.log("readback disabled after GL error 0x" + Integer.toHexString(error));
                return;
            }
            checked++;
            int mismatch = sample.mismatch(source);
            if (mismatch >= 0 && ++mismatches <= 16)
                TerrainHooks.log("readback mismatch frame=" + frame + " index=" + index + " handle=" + handle
                    + " dest=" + (dest + skip) + " length=" + length + " byte=" + mismatch
                    + " cpu=" + (source.get(mismatch) & 255) + " gpu=" + (sample.get(mismatch) & 255));
        } catch (RuntimeException | LinkageError e) {
            disabled = true;
            TerrainHooks.log("readback disabled " + e);
        }
    }
}
