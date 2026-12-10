package com.gtmfissionreactor.machine;

import com.gtmfissionreactor.GtmFissionReactorMod;
import com.gtmfissionreactor.block.FissionFuelBlock;
import com.gtmfissionreactor.block.FissionFuelBlockEntity;
import com.gtmfissionreactor.block.NeutroniumAbsorberBlock;
import com.gtmfissionreactor.config.ReactorConfig;
import com.gtmfissionreactor.registration.ReactorRegistration;
import com.gregtechceu.gtceu.api.block.ICoilType;
import com.gregtechceu.gtceu.api.gui.fancy.FancyMachineUIWidget;
import com.gregtechceu.gtceu.api.gui.fancy.IFancyUIProvider;
import com.gregtechceu.gtceu.api.gui.widget.IntInputWidget;
import com.gregtechceu.gtceu.api.capability.IEnergyContainer;
import com.gregtechceu.gtceu.api.capability.recipe.IO;
import com.gregtechceu.gtceu.api.machine.IMachineBlockEntity;
import com.gregtechceu.gtceu.api.machine.multiblock.WorkableElectricMultiblockMachine;
import com.gregtechceu.gtceu.api.machine.multiblock.part.MultiblockPartMachine;
import com.gregtechceu.gtceu.api.machine.property.GTMachineModelProperties;
import com.gregtechceu.gtceu.api.machine.trait.RecipeLogic;
import com.gregtechceu.gtceu.api.pattern.error.PatternStringError;
import com.gregtechceu.gtceu.api.pattern.util.RelativeDirection;
import com.gregtechceu.gtceu.api.recipe.GTRecipe;
import com.gregtechceu.gtceu.api.recipe.GTRecipeType;
import com.gregtechceu.gtceu.api.recipe.RecipeHelper;
import com.gregtechceu.gtceu.common.block.CoilBlock;
import com.gregtechceu.gtceu.common.data.GTRecipeTypes;
import com.gregtechceu.gtceu.common.machine.multiblock.part.EnergyHatchPartMachine;
import com.lowdragmc.lowdraglib.gui.texture.IGuiTexture;
import com.lowdragmc.lowdraglib.gui.texture.ItemStackTexture;
import com.lowdragmc.lowdraglib.gui.widget.LabelWidget;
import com.lowdragmc.lowdraglib.gui.widget.Widget;
import com.lowdragmc.lowdraglib.gui.widget.WidgetGroup;
import com.lowdragmc.lowdraglib.syncdata.annotation.DescSynced;
import com.lowdragmc.lowdraglib.syncdata.annotation.Persisted;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * The fission reactor controller. All reactor logic is hosted here; the fuel blocks only store
 * their own remaining durability.
 *
 * While the structure is formed and work is enabled (no recipe needed), power is emitted every tick:
 * heat^2 * the heat the fuel blocks add per cycle * power_factor, at most what the output energy hatch
 * can pass. Advanced fuel has a larger heat per face, so it produces noticeably more power at the same
 * temperature than low-grade fuel.
 *
 * Every cycle (configurable, 100 ticks by default):
 *
 *  - every contact face between two fuel blocks adds heat from both of its sides and each side wears
 *    the touching block down by its own loss;
 *  - a block whose durability reaches 0 turns into the next decayed stage with the inherited cap;
 *  - the heat drops by the lower of ratio * heat and the flat value;
 *  - when the heat is over the coil limit, the centre block may explode (see settleCycle), unless
 *    explosions are disabled in the config, in which case heat is capped at the coil limit.
 *
 * Reactor numbers come from config/gtmfissionreactor-common.toml; fuel numbers come from the
 * fission_fuel data files. The heat is only kept in the placed controller, a broken controller loses it.
 */
public class FissionReactorMachine extends WorkableElectricMultiblockMachine {

    /** Heat the fuel blocks added in the last cycle; the "calorific value" of the power formula. */
    private long fuelHeatGain;

    /** Total heat of the reactor. Not written to the item, so a broken controller loses its heat. */
    @Persisted(key = "Heat")
    @DescSynced
    private long heat;
    /** Highest heat the coils can take (the coil's temperature); above it the reactor overheats. */
    @DescSynced
    private int maxHeat;
    /** Heat change of the last cycle, in K per second; only for the UI. */
    @DescSynced
    private long heatRate;
    /** Cooling of the last cycle's coolant, in K per second; only for the UI. */
    @DescSynced
    private long coolingRate;
    /** Heat the fuel blocks added in the last cycle, in K per second; only for the UI. */
    @DescSynced
    private long gainRate;
    /** Heat the natural decay took off in the last cycle, in K per second; only for the UI. */
    @DescSynced
    private long decayRate;
    /** Power emitted in the last tick; only for the UI. */
    private long outputEuT;
    /** Voltage of the output energy hatch, 0 without one; only for the UI. */
    private long outputVoltage;
    /**
     * Redstone threshold in K from the GUI. When it is not 0 and the heat is over it, the smart casings
     * emit a redstone signal.
     */
    @Persisted(key = "RedstoneThreshold")
    @DescSynced
    private int redstoneThreshold;
    /** The positions of the smart casings of the formed structure. */
    private List<BlockPos> smartCasings = List.of();

    public FissionReactorMachine(IMachineBlockEntity holder) {
        super(holder);
        subscribeServerTick(this::reactorTick);
    }

    /**
     * In production 1.20.1 the synced fields' reflection names are obfuscated, so LDLib's
     * markDirty("heat") style lookup (by field name) throws "No sync field with name ...".
     * Mark every managed field instead - the extra sync traffic here is once per second at most.
     */
    private void markManagedDirty() {
        for (var key : getFieldHolder().getFields()) {
            var ref = getSyncStorage().getFieldByKey(key);
            if (ref != null) ref.markAsDirty();
        }
    }

    public int getRedstoneThreshold() {
        return redstoneThreshold;
    }

    /** Clamped to 0..Integer.MAX_VALUE, negative values (typed in from the client) are treated as 0. */
    public void setRedstoneThreshold(int value) {
        if (value == redstoneThreshold) return;
        redstoneThreshold = Math.max(0, value);
        markManagedDirty();
        updateRedstoneOutput();
    }

    /** A left-side tab with the temperature at which the smart casings start emitting redstone. */
    private final IFancyUIProvider redstoneTab = new IFancyUIProvider() {
        @Override
        public Widget createMainPage(FancyMachineUIWidget ui) {
            WidgetGroup page = new WidgetGroup(0, 0, 176, 120);
            // Component constructor leaves textSupplier null, which crashes the server-side
            // detectAndSendChanges; use the supplier form so both sides have a value.
            page.addWidget(new LabelWidget(10, 12,
                    () -> Component.translatable("gtmfissionreactor.gui.redstone_threshold").getString()));
            page.addWidget(new IntInputWidget(10, 34, 130, 20,
                    FissionReactorMachine.this::getRedstoneThreshold,
                    FissionReactorMachine.this::setRedstoneThreshold).setMin(0).setMax(Integer.MAX_VALUE));
            return page;
        }

        @Override
        public IGuiTexture getTabIcon() {
            return new ItemStackTexture(Items.REDSTONE);
        }

        @Override
        public Component getTitle() {
            return Component.translatable("gtmfissionreactor.gui.redstone_tab");
        }
    };

    @Override
    public List<IFancyUIProvider> getSubTabs() {
        List<IFancyUIProvider> tabs = new ArrayList<>(super.getSubTabs());
        tabs.add(redstoneTab);
        return tabs;
    }

    /** True when the smart casings emit a redstone signal: a threshold is set and the heat is over it. */
    public boolean emitsRedstone() {
        return isFormed() && redstoneThreshold != 0 && heat > redstoneThreshold;
    }

    /** The signal a smart casing of this reactor gives: 15 while the reactor emits, else 0. */
    public int redstoneSignal() {
        return emitsRedstone() ? 15 : 0;
    }

    /** The line "max recipe tier" shows the controller's tier (IV), not the ULV of its unused recipe logic. */
    @Override
    public int getTier() {
        return getDefinition().getTier();
    }

    public long getHeat() { return heat; }

    /** Highest heat the coils can take; the reactor is overheated above it. */
    public int getMaxHeat() { return maxHeat; }

    public boolean isOverheated() { return heat > maxHeat; }

    public long getOutputEuT() { return outputEuT; }

    /** The reactor runs as soon as it is formed and work is enabled: no recipe, no maintenance check. */
    public boolean isRunning() {
        return isFormed() && isWorkingEnabled();
    }

    /** GT shows "producing" lines only for active machines; a running reactor is active. */
    @Override
    public boolean isActive() { return isRunning(); }

    /** Voltage of the output energy hatch of the last tick (the Jade "producing" line is rated by it). */
    public long getOutputVoltage() { return outputVoltage; }

    /**
     * An overheated reactor cannot be switched off: not with the GUI button, not with the soft hammer.
     * The stored switch is left alone, so the reactor pauses by itself once it is back under the limit.
     */
    @Override
    public boolean isWorkingEnabled() {
        return isOverheated() || super.isWorkingEnabled();
    }

    @Override
    public void setWorkingEnabled(boolean allowed) {
        super.setWorkingEnabled(isOverheated() || allowed);
    }

    public long getHeatRate() { return heatRate; }
    public long getCoolingRate() { return coolingRate; }
    public long getGainRate() { return gainRate; }
    public long getDecayRate() { return decayRate; }

    /**
     * The built-in recipe logic only ever searches the dummy type. The coolant type is listed on the
     * controller for JEI (category + catalyst) but its recipes are consumed by the reactor cycle itself.
     */
    @Override
    public GTRecipeType getRecipeType() {
        return GTRecipeTypes.DUMMY_RECIPES;
    }

    // ---------- GUI (Forge 1.20.1: addDisplayText + LDLib widgets) ----------

    /** The controller's display lines, like GT's own multiblock machines. */
    @Override
    public void addDisplayText(java.util.List<Component> textList) {
        super.addDisplayText(textList);
        // GT's recipe tier and recipe-logic status make no sense here: this machine has no recipes
        // and runs on its own. Drop those two lines and write our own status below.
        textList.removeIf(line -> {
            if (!(line.getContents() instanceof TranslatableContents translatable)) return false;
            return switch (translatable.getKey()) {
                case "gtceu.multiblock.max_recipe_tier", "gtceu.multiblock.idling",
                        "gtceu.multiblock.running", "gtceu.multiblock.work_paused" -> true;
                default -> false;
            };
        });
        if (!isFormed()) return;
        textList.add(Component.translatable(isRunning()
                        ? "gtmfissionreactor.multiblock.running_safe"
                        : "gtmfissionreactor.multiblock.paused_safe")
                .withStyle(isRunning() ? ChatFormatting.GREEN : ChatFormatting.GOLD));
        textList.add(heatLine(heat, maxHeat));
        textList.add(heatChange(heatRate, gainRate, decayRate, coolingRate, heat > maxHeat));
        textList.add(Component.translatable("gtmfissionreactor.multiblock.power",
                format(outputEuT), format(getMaxOutputEuT())));
        if (heat > maxHeat && maxHeat > 0) {
            textList.add(Component.translatable("gtmfissionreactor.multiblock.overheat_warning")
                    .withStyle(ChatFormatting.RED));
        }
        if (emitsRedstone()) {
            textList.add(Component.translatable("gtmfissionreactor.multiblock.redstone_active")
                    .withStyle(ChatFormatting.RED));
        }
    }

    /** The power at the coil limit with the fuel's current heat output: the most this reactor may produce. */
    public long getMaxOutputEuT() {
        return powerForHeat(maxHeat, fuelHeatGain, ReactorConfig.powerFactor());
    }

    /** Power at a given heat: heat^2 * heat added by the fuel blocks per cycle * power_factor. */
    public static long powerForHeat(long heat, long fuelHeatGain, double powerFactor) {
        return heat <= 0 || fuelHeatGain <= 0 ? 0
                : (long) (Math.pow(heat, 2) * fuelHeatGain * powerFactor);
    }

    /** Heat left after one cycle's cooling: the lower of ratio * heat and the flat value is taken off. */
    public static long decayHeat(long heat) {
        return Math.max(0, heat - Math.min(Math.round(heat * ReactorConfig.heatDecayRatio()),
                ReactorConfig.heatDecayFlat()));
    }

    // ---------- Structure ----------

    /** The coil limit is the temperature of the reactor's coils, read when the structure forms. */
    @Override
    public void onStructureFormed() {
        super.onStructureFormed();
        Level level = getLevel();
        if (level == null) return;
        // Coils are plain blocks, not multiblock parts: look them up in the checked structure.
        // All of them must be the same coil, or the structure is not formed (like GT's own coil machines).
        ICoilType[] coilType = { null };
        for (BlockPos pos : getMultiblockState().getCache()) {
            BlockState state = level.getBlockState(pos);
            if (!(state.getBlock() instanceof CoilBlock coil)) continue;
            if (coilType[0] == null) {
                coilType[0] = coil.coilType;
            } else if (coilType[0] != coil.coilType) {
                setError(new PatternStringError("gtceu.multiblock.pattern.error.coils"));
                break;
            }
        }
        maxHeat = coilType[0] == null ? 0 : coilType[0].getCoilTemperature();

        // Every face of a neutronium absorber that touches a fuel block (not another absorber) raises the
        // limit by 2.5% of the coil temperature.
        int[] faces = { 0 };
        for (BlockPos pos : getMultiblockState().getCache()) {
            BlockState state = level.getBlockState(pos);
            if (!(state.getBlock() instanceof FissionFuelBlock block) || !block.isAbsorber()) continue;
            for (Direction direction : Direction.values()) {
                if (level.getBlockState(pos.relative(direction)).getBlock() instanceof FissionFuelBlock neighbour
                        && !neighbour.isAbsorber()) {
                    faces[0]++;
                }
            }
        }
        maxHeat += Math.round(maxHeat * faces[0] * NeutroniumAbsorberBlock.BONUS_PER_FACE);

        // The smart casings are the centres of the other five faces of the cube; the controller sits on the
        // sixth. They are the redstone output. The centre of the cube is 3 blocks behind the controller.
        BlockPos centre = getPos().relative(
                RelativeDirection.BACK.getRelativeFacing(getFrontFacing(), getUpwardsFacing(), isFlipped()), 3);
        List<BlockPos> casings = new ArrayList<>();
        for (RelativeDirection side : new RelativeDirection[] { RelativeDirection.BACK, RelativeDirection.UP,
                RelativeDirection.DOWN, RelativeDirection.LEFT, RelativeDirection.RIGHT }) {
            BlockPos pos = centre.relative(side.getRelativeFacing(getFrontFacing(), getUpwardsFacing(), isFlipped()), 3);
            BlockEntity be = level.getBlockEntity(pos);
            if (be instanceof com.gregtechceu.gtceu.api.blockentity.MetaMachineBlockEntity mbe
                    && mbe.getMetaMachine() instanceof ReactorSmartCasingMachine) {
                casings.add(pos.immutable());
            }
        }
        smartCasings = casings;
    }

    @Override
    public void onStructureInvalid() {
        super.onStructureInvalid();
        updateRedstoneOutput();
        smartCasings = List.of();
    }

    private void setError(PatternStringError error) {
        getMultiblockState().setError(error);
    }

    /** Tells the blocks next to the smart casings to re-read their signal (done every cycle). */
    private void updateRedstoneOutput() {
        Level level = getLevel();
        if (level == null || level.isClientSide) return;
        // Always refreshed: a missed neighbour update would leave the wire latched.
        for (BlockPos pos : smartCasings) {
            if (level.isLoaded(pos)) {
                BlockEntity be = level.getBlockEntity(pos);
                if (be instanceof com.gregtechceu.gtceu.api.blockentity.MetaMachineBlockEntity mbe
                        && mbe.getMetaMachine() instanceof ReactorSmartCasingMachine casing) {
                    casing.refreshNeighbours();
                }
            }
        }
    }

    // ---------- Ticking ----------

    private void reactorTick() {
        updateScreenStatus();
        outputEuT = 0;
        outputVoltage = 0;
        if (!isRunning()) return;

        outputEuT = emitEnergy();
        if (getOffsetTimer() % ReactorConfig.cycleTicks() == 0) {
            settleCycle();
            updateRedstoneOutput();
        }
    }

    /**
     * The controller screen shows the recipe logic status like every GT machine: WORKING lights it up.
     * The reactor has no recipe, so the status follows "running" here, except that overheating uses
     * SUSPEND to switch the front screen to its warning animation.
     */
    private void updateScreenStatus() {
        RecipeLogic.Status current = getRenderState().getValue(GTMachineModelProperties.RECIPE_LOGIC_STATUS);
        // SUSPEND drives the warning overlay on the front screen while overheated.
        RecipeLogic.Status wanted = isFormed() && isOverheated() ? RecipeLogic.Status.SUSPEND
                : isRunning() ? RecipeLogic.Status.WORKING
                : current == RecipeLogic.Status.WORKING ? RecipeLogic.Status.IDLE : current;
        if (wanted != current) {
            setRenderState(getRenderState().setValue(GTMachineModelProperties.RECIPE_LOGIC_STATUS, wanted));
        }
    }

    /** Feeds the output energy hatch with this tick's power, capped at what the hatch can pass. */
    private long emitEnergy() {
        long euT = powerForHeat(heat, fuelHeatGain, ReactorConfig.powerFactor());
        long emitted = 0;
        for (var part : getParts()) {
            if (part.self() instanceof EnergyHatchPartMachine hatch && hatch.energyContainer.getHandlerIO() == IO.OUT) {
                IEnergyContainer container = hatch.energyContainer;
                long limit = container.getOutputVoltage() * container.getOutputAmperage();
                outputVoltage = Math.max(outputVoltage, container.getOutputVoltage());
                emitted += container.addEnergy(Math.min(euT, limit));
            }
        }
        return Math.min(emitted, euT);
    }

    // ---------- Settlement ----------

    private void settleCycle() {
        Level level = getLevel();
        List<FissionFuelBlockEntity> cells = new ArrayList<>();
        List<Double> losses = new ArrayList<>();
        double[] heatGain = {0};

        // Every fuel block, seen from its own side: it takes heat and wear from each touching fuel block.
        for (BlockPos pos : getMultiblockState().getCache()) {
            BlockPos at = pos.immutable();
            if (!level.isLoaded(at)) continue;
            BlockEntity be = level.getBlockEntity(at);
            if (!(be instanceof FissionFuelBlockEntity cell)) continue;
            double loss = 0;
            for (Direction direction : Direction.values()) {
                BlockState neighbourState = level.getBlockState(at.relative(direction));
                if (neighbourState.getBlock() instanceof FissionFuelBlock neighbour) {
                    heatGain[0] += neighbour.heatPerFace();
                    loss += neighbour.durabilityLoss();
                }
            }
            cells.add(cell);
            losses.add(loss);
        }

        // Coolant first, then the natural cooling of the cycle.
        long gain = Math.round(heatGain[0]);
        fuelHeatGain = gain;
        long cooling = applyCoolant(heat + gain);
        long afterCooling = heat + gain - cooling;
        long settled = decayHeat(afterCooling);
        // Without explosions the coil limit is a hard cap on the temperature.
        if (!ReactorConfig.canExplode() && maxHeat > 0) {
            settled = Math.min(settled, maxHeat);
        }
        int cycleTicks = ReactorConfig.cycleTicks();
        // Rates are shown per second, whatever the cycle length is.
        long perSecond = 20;
        gainRate = gain * perSecond / cycleTicks;
        coolingRate = cooling * perSecond / cycleTicks;
        decayRate = (afterCooling - settled) * perSecond / cycleTicks;
        heatRate = (settled - heat) * perSecond / cycleTicks;
        markManagedDirty();
        setHeat(settled);

        // Only consumable blocks wear down; a fully decayed block never has its durability settled.
        // Unbreaking N divides the wear by N + 1, so the block lasts (N + 1) times as long.
        for (int i = 0; i < cells.size(); i++) {
            FissionFuelBlockEntity cell = cells.get(i);
            if (cell.fuelBlock().maxDurability() < 0) continue;
            double left = cell.getDurability() - losses.get(i) / (cell.unbreakingLevel() + 1);
            if (left > 0) {
                cell.setDurability(left);
            } else {
                decay(cell);
            }
        }

        checkOverheat();
    }

    /**
     * Overheating: every Kelvin over the coil limit adds (1 / limit * factor) to the chance (per cycle)
     * that the centre block explodes. The strength is one unit per overheat_kelvin_per_power Kelvin over
     * the limit, at least 1 and at most max_explosion_power. reactor_can_explode controls whether this
     * explosion happens at all.
     */
    private void checkOverheat() {
        if (!ReactorConfig.canExplode()) return;
        long over = heat - maxHeat;
        if (over <= 0 || maxHeat <= 0) return;
        Level level = getLevel();
        float chance = (float) over / maxHeat * (float) ReactorConfig.overheatChanceFactor();
        if (level.getRandom().nextFloat() >= chance) return;
        float power = (float) Math.min(ReactorConfig.maxExplosionPower(),
                Math.max(1, over / Math.max(1, ReactorConfig.overheatKelvinPerPower())));
        BlockPos centre = getPos().relative(
                RelativeDirection.BACK.getRelativeFacing(getFrontFacing(), getUpwardsFacing(), isFlipped()), 3);
        // 1.20.1 GTCEu has no GTUtil.doExplosion; use the vanilla explosion directly.
        level.explode(null, centre.getX() + 0.5, centre.getY() + 0.5, centre.getZ() + 0.5,
                power, net.minecraft.world.level.Level.ExplosionInteraction.BLOCK);
        GtmFissionReactorMod.LOGGER.info("Reactor at {} overheated: heat {}, coil limit {}, explosion power {}",
                getPos(), heat, maxHeat, power);
        setHeat(0);
    }

    /** A spent fuel block turns into the next decayed stage, which starts with its full (inherited) cap. */
    private void decay(FissionFuelBlockEntity cell) {
        FissionFuelBlock next = cell.fuelBlock().nextStage();
        if (next == null) {
            cell.setDurability(0);
            return;
        }
        BlockPos pos = cell.getBlockPos();
        getLevel().setBlock(pos, next.defaultBlockState(), Block.UPDATE_ALL);
        BlockEntity be = getLevel().getBlockEntity(pos);
        if (be instanceof FissionFuelBlockEntity fresh) {
            fresh.setDurability(next.maxDurability());
            // The enchantment stays with the block through every stage.
            fresh.setUnbreakingLevel(cell.unbreakingLevel());
        }
    }

    // ---------- Coolant ----------

    /**
     * Consumes one coolant recipe per cycle from the fluid input hatch: the strongest coolant that the
     * hatch can supply is taken. Returns the cooling in K, never more than the heat it is applied to
     * (nothing is consumed while the reactor has no heat).
     */
    private long applyCoolant(long hot) {
        if (hot <= 0) return 0;
        GTRecipeType type = ReactorRegistration.COOLANT_RECIPES;
        List<GTRecipe> coolants = new ArrayList<>(type.getRecipesInCategory(type.getCategory()));
        coolants.sort(Comparator.comparingInt(recipe -> -coolingOf(recipe)));
        for (GTRecipe recipe : coolants) {
            int cooling = coolingOf(recipe);
            if (cooling <= 0) continue;
            if (!RecipeHelper.matchRecipe(this, recipe).isSuccess()) continue;
            if (!RecipeHelper.handleRecipeIO(this, recipe, IO.IN, null).isSuccess()) continue;
            return Math.min(cooling, hot);
        }
        return 0;
    }

    private static int coolingOf(GTRecipe recipe) {
        return recipe.data.getInt("cooling");
    }

    // ---------- Rate line (GUI and Jade) ----------

    /**
     * The line "heat change: total / self-heating / natural decay / coolant cooling", without the unit.
     * Only the numbers are coloured (the separators stay as they are): total orange, red over the coil limit,
     * yellow when negative; purple, pink and light blue for the three parts.
     */
    public static Component heatChange(long total, long gain, long decay, long cooling, boolean overheated) {
        ChatFormatting totalColor = total < 0 ? ChatFormatting.YELLOW
                : overheated ? ChatFormatting.RED : ChatFormatting.GOLD;
        return Component.translatable("gtmfissionreactor.multiblock.heat_change",
                Component.literal((total >= 0 ? "+" : "") + format(total)).withStyle(totalColor),
                Component.literal("+" + format(gain)).withStyle(ChatFormatting.DARK_PURPLE),
                Component.literal("-" + format(decay)).withStyle(ChatFormatting.LIGHT_PURPLE),
                Component.literal("-" + format(cooling)).withStyle(ChatFormatting.AQUA));
    }

    /** Like the turbine's "speed: current / max" lines: heat against the coil limit, red when over it. */
    public static Component heatLine(long heat, long maxHeat) {
        return Component.translatable("gtmfissionreactor.multiblock.heat",
                Component.literal(format(heat)).withStyle(heat > maxHeat ? ChatFormatting.RED : ChatFormatting.WHITE),
                format(maxHeat));
    }

    public static String format(long value) {
        return String.format(Locale.ROOT, "%,d", value);
    }

    private void setHeat(long value) {
        this.heat = value;
        markManagedDirty();
    }

    // ---------- Overheat smoke (client) ----------

    /** Black smoke rising from the top block of the small crosses on the four side faces. */
    @Override
    public void animateTick(RandomSource random) {
        if (!isOverheated() || !isFormed()) return;
        Level level = getLevel();
        if (level == null || !level.isClientSide) return;
        for (RelativeDirection side : new RelativeDirection[] { RelativeDirection.FRONT, RelativeDirection.BACK,
                RelativeDirection.LEFT, RelativeDirection.RIGHT }) {
            if (random.nextFloat() >= 0.3F) continue;
            BlockPos top = getPos()
                    .relative(side.getRelativeFacing(getFrontFacing(), getUpwardsFacing(), isFlipped()), 3)
                    .above();
            level.addParticle(ParticleTypes.LARGE_SMOKE,
                    top.getX() + 0.5, top.getY() + 0.9, top.getZ() + 0.5,
                    0, 0.3F + 0.1F * random.nextFloat(), 0);
        }
    }
}
