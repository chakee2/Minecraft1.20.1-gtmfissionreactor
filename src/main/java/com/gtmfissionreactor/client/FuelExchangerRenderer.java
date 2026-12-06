package com.gtmfissionreactor.client;

import com.gtmfissionreactor.block.FissionFuelBlock;
import com.gtmfissionreactor.item.FuelExchangerBehavior;
import com.gtmfissionreactor.registration.ReactorRegistration;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderStateShard;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.common.MinecraftForge;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Draws a translucent copy of every fully decayed fuel block near a player holding the fuel exchanger:
 * the block's own model, on top of the world (no depth test), so the fuel is seen through the casing.
 * The block the crosshair is on is drawn enlarged and brightened.
 */
public final class FuelExchangerRenderer {

    /** Unselected blocks: alpha. */
    private static final float ALPHA = 0.4F;
    /** Selected block: alpha, and how far its texture is pulled towards white (the highlight). */
    private static final float ALPHA_SELECTED = 0.6F;
    private static final float WHITEN_SELECTED = 0.5F;
    private static final float SELECTED_SCALE = 1.2F;

    /**
     * Same trick as EnderIO's travel-target overlay: reuse a normal translucency render type's
     * shaders and vertex format, but skip the depth test so the highlight shows through casings.
     */
    private static final RenderType OVERLAY = new DepthIgnoringRenderType(
            RenderType.entityTranslucent(TextureAtlas.LOCATION_BLOCKS));

    private static final class DepthIgnoringRenderType extends RenderType {
        private final RenderType parent;

        private DepthIgnoringRenderType(RenderType parent) {
            super("gtmfissionreactor_fuel_overlay", parent.format(), parent.mode(),
                    parent.bufferSize(), false, false, () -> {}, () -> {});
            this.parent = parent;
        }

        @Override
        public void setupRenderState() {
            parent.setupRenderState();
            RenderSystem.disableDepthTest();
        }

        @Override
        public void clearRenderState() {
            RenderSystem.enableDepthTest();
            parent.clearRenderState();
        }
    }

    private FuelExchangerRenderer() {}

    public static void init() {
        MinecraftForge.EVENT_BUS.addListener(FuelExchangerRenderer::onRenderLevelStage);
    }

    private static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRIPWIRE_BLOCKS) return;
        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        Player player = mc.player;
        if (level == null || player == null) return;
        if (player.getMainHandItem().getItem() != ReactorRegistration.FUEL_EXCHANGER.get()
                && player.getOffhandItem().getItem() != ReactorRegistration.FUEL_EXCHANGER.get()) return;

        BlockPos selected = FuelExchangerBehavior.findTarget(level, player);
        Vec3 eye = player.getEyePosition();
        List<BlockPos> blocks = new ArrayList<>();
        double range = FuelExchangerBehavior.RANGE;
        double rangeSq = range * range;
        // Chunk section by chunk section: a section whose palette has no fuel block is skipped without
        // looking at its blocks, which keeps a 32 block radius cheap.
        for (int chunkX = Mth.floor(eye.x - range) >> 4; chunkX <= Mth.floor(eye.x + range) >> 4; chunkX++) {
            for (int chunkZ = Mth.floor(eye.z - range) >> 4; chunkZ <= Mth.floor(eye.z + range) >> 4; chunkZ++) {
                if (!level.hasChunk(chunkX, chunkZ)) continue;
                LevelChunk chunk = (LevelChunk) level.getChunk(chunkX, chunkZ);
                LevelChunkSection[] sections = chunk.getSections();
                for (int s = 0; s < sections.length; s++) {
                    LevelChunkSection section = sections[s];
                    if (section.hasOnlyAir() || !section.maybeHas(state -> state.getBlock() instanceof FissionFuelBlock)) {
                        continue;
                    }
                    for (int x = 0; x < 16; x++) {
                        for (int y = 0; y < 16; y++) {
                            for (int z = 0; z < 16; z++) {
                                if (section.getBlockState(x, y, z).getBlock() instanceof FissionFuelBlock fuel
                                        && fuel.isFullyDecayed()) {
                                    BlockPos pos = new BlockPos(chunkX * 16 + x,
                                            level.getMinBuildHeight() + s * 16 + y, chunkZ * 16 + z);
                                    if (pos.distToCenterSqr(eye) <= rangeSq) blocks.add(pos);
                                }
                            }
                        }
                    }
                }
            }
        }
        if (blocks.isEmpty()) return;

        // Far blocks first, so nearer overlays blend over farther ones; the selected block last.
        blocks.sort(Comparator.comparingDouble(pos -> -pos.distToCenterSqr(eye)));
        blocks.sort(Comparator.comparing(pos -> pos.equals(selected)));

        Vec3 camera = event.getCamera().getPosition();
        PoseStack pose = event.getPoseStack();
        pose.pushPose();
        // The event's stack already carries the camera rotation: only the camera offset is needed.
        pose.translate(-camera.x, -camera.y, -camera.z);
        VertexConsumer buffer = mc.renderBuffers().bufferSource().getBuffer(OVERLAY);
        for (BlockPos pos : blocks) {
            boolean isSelected = pos.equals(selected);
            pose.pushPose();
            pose.translate(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
            if (isSelected) pose.scale(SELECTED_SCALE, SELECTED_SCALE, SELECTED_SCALE);
            pose.translate(-0.5, -0.5, -0.5);
            renderBlock(level, pos, pose, buffer,
                    isSelected ? WHITEN_SELECTED : 0.0F, isSelected ? ALPHA_SELECTED : ALPHA);
            pose.popPose();
        }
        pose.popPose();
        // Flush here so our render type's setup/clear (depth test off) wraps this draw only.
        mc.renderBuffers().bufferSource().endBatch(OVERLAY);
    }

    /** The block's baked model, every face, made translucent and (for the selected block) brightened by hand. */
    private static void renderBlock(Level level, BlockPos pos, PoseStack pose, VertexConsumer buffer,
                                    float whiten, float alpha) {
        BlockState state = level.getBlockState(pos);
        BakedModel model = Minecraft.getInstance().getBlockRenderer().getBlockModelShaper().getBlockModel(state);
        List<net.minecraft.client.renderer.block.model.BakedQuad> all =
                new ArrayList<>(model.getQuads(state, null, RandomSource.create()));
        for (Direction side : Direction.values()) {
            all.addAll(model.getQuads(state, side, RandomSource.create()));
        }
        PoseStack.Pose matrices = pose.last();
        for (net.minecraft.client.renderer.block.model.BakedQuad quad : all) {
            int[] v = quad.getVertices();
            for (int j = 0; j < 4; j++) {
                int o = j * 8;
                int color = v[o + 3];
                float r = (color & 255) / 255F, g = (color >>> 8 & 255) / 255F, b = (color >>> 16 & 255) / 255F;
                r += (1 - r) * whiten;
                g += (1 - g) * whiten;
                b += (1 - b) * whiten;
                byte nx = (byte) v[o + 7], ny = (byte) (v[o + 7] >>> 8), nz = (byte) (v[o + 7] >>> 16);
                buffer.vertex(matrices.pose(), Float.intBitsToFloat(v[o]), Float.intBitsToFloat(v[o + 1]),
                                Float.intBitsToFloat(v[o + 2]))
                        .color(r, g, b, alpha)
                        .uv(Float.intBitsToFloat(v[o + 4]), Float.intBitsToFloat(v[o + 5]))
                        .overlayCoords(net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY)
                        .uv2(LightTexture.FULL_BRIGHT)
                        .normal(matrices.normal(), nx, ny, nz)
                        .endVertex();
            }
        }
    }
}
