package homl.terrain;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodHandleDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.security.MessageDigest;
import java.security.ProtectionDomain;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static java.lang.constant.ConstantDescs.*;
import static java.lang.constant.DirectMethodHandleDesc.Kind.*;

/** 26.2 only. Instrument the client in memory, never replace files in a save or version. */
public final class TerrainAgent implements ClassFileTransformer {
    private static final String VERTEX = "com/mojang/blaze3d/vertex/";
    private static final String RENDER = "net/minecraft/client/renderer/";
    private static final String DISPATCHER = RENDER + "chunk/SectionRenderDispatcher";
    private static final String SECTION = DISPATCHER + "$RenderSection";
    private static final String UNIFORMS = RENDER + "DynamicUniformStorage";
    private static final String UBER = VERTEX + "UberGpuBuffer";
    private static final String CPU = VERTEX + "StagingBuffer$Cpu";
    private static final String ENCODER = "com/mojang/blaze3d/opengl/GlCommandEncoder";
    private static final String SURFACE = "com/mojang/blaze3d/opengl/GlSurface";
    private static final ClassDesc HOOKS = ClassDesc.of("homl.terrain.TerrainHooks");
    private static final ClassDesc GL = ClassDesc.of("org.lwjgl.opengl.GL11C");
    private static final ClassDesc SYSTEM = ClassDesc.of("com.mojang.blaze3d.systems.RenderSystem");
    private static final ClassDesc GPU = ClassDesc.of("com.mojang.blaze3d.buffers.GpuBuffer");
    private static final ClassDesc BYTE_BUFFER = ClassDesc.of("java.nio.ByteBuffer");
    private static final ClassDesc TLSF = ClassDesc.ofInternalName(VERTEX + "TlsfAllocator");
    private static final MethodTypeDesc FREE = MethodTypeDesc.of(CD_void, TLSF.nested("Allocation"));
    private static final MethodTypeDesc QUEUE = MethodTypeDesc.of(CD_void, ClassDesc.of("java.lang.Runnable"));

    // Pin the methods' surrounding classes as well. A modded class may have different
    // ownership rules or local variables even if the method descriptors still match.
    static final Map<String, String> VANILLA = Map.of(
        UBER, "6301ebddd01618591f862d2ceb1f185a98d0569700cdc31a1f03d9b6fa725cb1",
        DISPATCHER, "2c14d4e917433d29b58dfa90a60f24911181ae845c8882547b216cbecd3638d8",
        SECTION, "86ef91ae6894fcdb639062e70be6b61c95dba59f990243f3ef6f3fbb6f71e879",
        UNIFORMS, "b0ac04bcfbde2373307be93d7cb759f6db6efb0b4baf2f0f18771226be60abff",
        CPU, "ac5cc17b3c180ac7c1d1ba03be22fe4a42dacba79ea2ac3fa2e1ffe17b2fb042",
        ENCODER, "817def104e86530ea2ec7eb6d23eaf4ade18e8ffbb6f5a551db47cecceb890ed",
        SURFACE, "42ac460acaae7b79693f0c3503ac92ded311703a92e0d6901e39ee89174789f8"
    );
    static final Set<String> MODES = Set.of("baseline", "fence", "finish", "no-sort", "ubo");
    private final String mode;
    private final boolean detailed = Boolean.getBoolean("homl.terrain.detailed");

    TerrainAgent(String mode) {
        this.mode = mode;
    }

    public static void premain(String mode, Instrumentation instrumentation) {
        if (mode == null || !MODES.contains(mode)) return;
        try {
            TerrainHooks.start(mode);
            instrumentation.addTransformer(new TerrainAgent(mode));
        } catch (Exception | LinkageError e) {
            System.err.println("[HOML] Terrain agent disabled " + e);
        }
    }

    @Override
    public byte[] transform(ClassLoader loader, String name, Class<?> redefined,
                            ProtectionDomain domain, byte[] bytes) {
        if (name == null || loader == null || !VANILLA.containsKey(name)) return null;
        try {
            ClassTransform patch = patchFor(name);
            if (patch == null) return null;
            String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            if (!VANILLA.get(name).equals(digest)) {
                TerrainHooks.log("skipped modified class " + name + " sha256=" + digest);
                return null;
            }
            if (Class.forName(TerrainHooks.class.getName(), false, loader) != TerrainHooks.class)
                throw new IllegalStateException("incompatible client class loader");
            ClassFile cf = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(
                    ClassHierarchyResolver.ofResourceParsing(loader).cached()));
            byte[] output = cf.transformClass(cf.parse(bytes), patch);
            TerrainHooks.log("installed " + name);
            return output;
        } catch (Exception | LinkageError e) {
            TerrainHooks.log("could not transform " + name + " " + e);
            return null;
        }
    }

    private ClassTransform patchFor(String name) {
        return switch (name) {
            case SURFACE -> prepend("present", b -> b
                .ldc(MethodHandleDesc.ofMethod(STATIC, GL, "glGetString", MethodTypeDesc.of(CD_String, CD_int)))
                .invokestatic(HOOKS, "present", MethodTypeDesc.of(CD_void, CD_MethodHandle)));
            case CPU -> ClassTransform.transformingMethodBodies(
                m -> m.methodName().equalsString("copyTo"), (b, element) -> {
                    if (element instanceof InvokeInstruction call && call.name().equalsString("writeToBuffer")) {
                        b.with(element);
                        b.aload(2).invokevirtual(GPU, "usage", MethodTypeDesc.of(CD_int))
                         .aload(2).invokevirtual(GPU, "size", MethodTypeDesc.of(CD_long))
                         .lload(3)
                         .aload(0).getfield(ClassDesc.ofInternalName(CPU), "stagingBuffer", BYTE_BUFFER)
                         .lload(5).lload(7);
                        if (detailed) {
                            var glBuffer = ClassDesc.of("com.mojang.blaze3d.opengl.GlBuffer");
                            b.aload(2).checkcast(glBuffer).invokevirtual(glBuffer, "handle", MethodTypeDesc.of(CD_int));
                        } else b.iconst_0();
                        b.invokestatic(HOOKS, "upload", MethodTypeDesc.of(CD_void,
                            CD_int, CD_long, CD_long, BYTE_BUFFER, CD_long, CD_long, CD_int));
                    } else b.with(element);
                });
            case ENCODER -> detailed ? auditDraws() : null;
            case UBER -> mode.equals("fence") ? deferredFree() : null;
            case DISPATCHER -> mode.equals("finish") ? prepend("uploadTerrainBuffersToGpu", b -> b
                .invokestatic(GL, "glFinish", MethodTypeDesc.of(CD_void))
                .invokestatic(HOOKS, "finished", MethodTypeDesc.of(CD_void))) : null;
            case SECTION -> mode.equals("no-sort") ? (builder, element) -> {
                if (element instanceof MethodModel m && m.methodName().equalsString("resortTransparency")) {
                    // Leave initial sorting, section rebuilds and their uploads intact.
                    builder.withMethodBody(m.methodName(), m.methodType(), m.flags().flagsMask(), b -> b
                        .invokestatic(HOOKS, "skippedResort", MethodTypeDesc.of(CD_void)).return_());
                } else builder.with(element);
            } : null;
            case UNIFORMS -> mode.equals("ubo") ? freshChunkUniforms() : null;
            default -> null;
        };
    }

    private static ClassTransform auditDraws() {
        ClassDesc pass = ClassDesc.of("com.mojang.blaze3d.opengl.GlRenderPass");
        ClassDesc draw = ClassDesc.of("com.mojang.blaze3d.systems.RenderPass$Draw");
        ClassDesc pipeline = ClassDesc.of("com.mojang.blaze3d.opengl.GlRenderPipeline");
        ClassDesc info = ClassDesc.of("com.mojang.blaze3d.pipeline.RenderPipeline");
        ClassDesc format = ClassDesc.of("com.mojang.blaze3d.vertex.VertexFormat");
        // Locals in the pinned 26.2 executeDrawMultiple: 5 = uniform names,
        // 8 = current draw, 9 = effective index type (including the sequential fallback).
        return ClassTransform.transformingMethodBodies(m -> m.methodName().equalsString("executeDrawMultiple"),
            (b, element) -> {
                b.with(element);
                if (element instanceof InvokeInstruction call && call.name().equalsString("drawFromBuffers")) {
                    b.aload(5).ldc("ChunkSection")
                     .invokeinterface(ClassDesc.of("java.util.Collection"), "contains", MethodTypeDesc.of(CD_boolean, CD_Object))
                     .ifThen(t -> t
                        .aload(8).invokevirtual(draw, "vertexBuffer", MethodTypeDesc.of(GPU))
                        .invokevirtual(GPU, "size", MethodTypeDesc.of(CD_long))
                        .aload(1).getfield(pass, "indexBuffer", GPU)
                        .invokevirtual(GPU, "size", MethodTypeDesc.of(CD_long))
                        .aload(1).getfield(pass, "pipeline", pipeline)
                        .invokevirtual(pipeline, "info", MethodTypeDesc.of(info))
                        .iconst_0().invokevirtual(info, "getVertexFormatBinding", MethodTypeDesc.of(format, CD_int))
                        .invokevirtual(format, "getVertexSize", MethodTypeDesc.of(CD_int))
                        .aload(9).getfield(ClassDesc.of("com.mojang.blaze3d.IndexType"), "bytes", CD_int)
                        .aload(8).invokevirtual(draw, "baseVertex", MethodTypeDesc.of(CD_int))
                        .aload(8).invokevirtual(draw, "firstIndex", MethodTypeDesc.of(CD_int))
                        .aload(8).invokevirtual(draw, "indexCount", MethodTypeDesc.of(CD_int))
                        .invokestatic(HOOKS, "draw", MethodTypeDesc.of(CD_void,
                            CD_long, CD_long, CD_int, CD_int, CD_int, CD_int, CD_int)));
                }
            });
    }

    private static ClassTransform deferredFree() {
        return ClassTransform.transformingMethodBodies(m -> m.methodName().equalsString("freeAllocation"),
            (b, element) -> {
                if (element instanceof InvokeInstruction call && call.owner().asSymbol().equals(TLSF)
                        && call.name().equalsString("free") && call.typeSymbol().equals(FREE)) {
                    // The stack holds (allocator, allocation). Only the return to the free
                    // list moves behind the fence. MC removes the mesh lookup immediately.
                    b.ldc(MethodHandleDesc.ofMethod(VIRTUAL, TLSF, "free", FREE))
                     .ldc(MethodHandleDesc.ofMethod(STATIC, SYSTEM, "queueFencedTask", QUEUE))
                     .invokestatic(SYSTEM, "isOnRenderThread", MethodTypeDesc.of(CD_boolean))
                     .invokestatic(HOOKS, "release", MethodTypeDesc.of(CD_void,
                         CD_Object, CD_Object, CD_MethodHandle, CD_MethodHandle, CD_boolean));
                } else b.with(element);
            });
    }

    private static ClassTransform freshChunkUniforms() {
        ClassDesc storage = ClassDesc.ofInternalName(UNIFORMS);
        // Use MC's own resize path to retire the old buffer at endFrame. Avoid
        // creating two buffers when this batch would have needed to grow anyway.
        return prepend("writeUniforms", b -> b
            .aload(0).getfield(storage, "label", CD_String)
            .aload(1).arraylength()
            .aload(0).getfield(storage, "capacity", CD_int)
            .invokestatic(HOOKS, "freshUniforms", MethodTypeDesc.of(CD_boolean, CD_String, CD_int, CD_int))
            .ifThen(t -> t.aload(0).aload(0).getfield(storage, "capacity", CD_int)
                .invokevirtual(storage, "resizeBuffers", MethodTypeDesc.of(CD_void, CD_int))));
    }

    private static ClassTransform prepend(String method, Consumer<CodeBuilder> entry) {
        return ClassTransform.transformingMethodBodies(m -> m.methodName().equalsString(method),
            new CodeTransform() {
                @Override public void atStart(CodeBuilder b) { entry.accept(b); }
                @Override public void accept(CodeBuilder b, CodeElement element) { b.with(element); }
            });
    }
}
