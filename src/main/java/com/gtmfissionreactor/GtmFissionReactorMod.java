package com.gtmfissionreactor;

import com.gtmfissionreactor.block.FissionFuelBlock;
import com.gtmfissionreactor.config.ReactorConfig;
import com.gtmfissionreactor.registration.ReactorRegistration;
import com.gregtechceu.gtceu.api.capability.GTCapabilityHelper;
import com.gregtechceu.gtceu.api.data.chemical.material.properties.HazardProperty.HazardTrigger;
import com.gregtechceu.gtceu.common.capability.MedicalConditionTracker;
import com.gregtechceu.gtceu.config.ConfigHolder;
import com.gregtechceu.gtceu.api.registry.registrate.GTRegistrate;
import com.gregtechceu.gtceu.common.data.GTCreativeModeTabs;
import com.gregtechceu.gtceu.common.data.GTMedicalConditions;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ItemLike;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.ItemTooltipEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.registries.RegisterEvent;

import java.util.ArrayList;
import java.util.List;

@Mod(GtmFissionReactorMod.MOD_ID)
public class GtmFissionReactorMod {
    public static final String MOD_ID = "gtmfissionreactor";

    public static final org.apache.logging.log4j.Logger LOGGER = org.apache.logging.log4j.LogManager.getLogger("GtmFissionReactor");

    /** Our own Registrate instance. GTCEu requires one per mod. */
    public static final GTRegistrate REGISTRATE = GTRegistrate.create(MOD_ID);

    public GtmFissionReactorMod() {
        // Forge 1.20.1: no mod event bus in the constructor, take it from the loading context.
        IEventBus modEventBus = FMLJavaModLoadingContext.get().getModEventBus();

        // No creative tab of our own: a Registrate-created tab ended up with every item added
        // twice (once by Registrate, once by us) and opening the inventory crashed.
        REGISTRATE.registerEventListeners(modEventBus);

        // Forge 1.20.1 GTCEu: recipe types must be created in its registration event,
        // not in the mod constructor (its recipe registries freeze while GTRecipeTypes loads).
        // Forge 1.20.1 GTCEu: addon materials are registered on MaterialEvent (the IGTAddon
        // registerMaterials() hook is not called in this version).
        // 1.20.1 needs its own material registry; otherwise U-233 items are generated under gtceu's
        // namespace instead of gtmfissionreactor's (and the loot table cannot find them).
        modEventBus.addListener(GtmFissionReactorMod::createMaterialRegistry);
        modEventBus.addListener(this::registerMaterials);
        modEventBus.addGenericListener(com.gregtechceu.gtceu.api.recipe.GTRecipeType.class, this::registerRecipeTypes);
        modEventBus.addGenericListener(com.gregtechceu.gtceu.api.machine.MachineDefinition.class, this::registerMachines);

        // Register all machines/materials.
        ReactorRegistration.init();

        // Reactor numbers live in config/gtmfissionreactor-common.toml (synced to clients).
        ModLoadingContext.get().registerConfig(
                ModConfig.Type.COMMON, ReactorConfig.SPEC, "gtmfissionreactor-common.toml");

        // Put our items into GregTech's own tabs, which JEI always indexes.
        modEventBus.addListener(GtmFissionReactorMod::buildCreativeTabContents);

        // Uranium 233 items/blocks/buckets are built by GTCEu with our Registrate, whose default tab is the
        // vanilla search tab. JEI skips that tab, so point the default at GT's material tabs first.
        modEventBus.addListener(EventPriority.HIGH, GtmFissionReactorMod::routeDefaultCreativeTab);

        // Fuel block tooltips (durability etc.) and their hazard; game-bus events.
        MinecraftForge.EVENT_BUS.addListener(GtmFissionReactorMod::onItemTooltip);
        MinecraftForge.EVENT_BUS.addListener(GtmFissionReactorMod::onPlayerTick);
        // Fuel numbers live in data/gtmfissionreactor/fission_fuel/*.json, overridable by a pack.
        MinecraftForge.EVENT_BUS.addListener(
                com.gtmfissionreactor.data.FissionFuelDataLoader::register);

        // The fuel exchanger's translucent block overlay is client only.
        if (FMLEnvironment.dist.isClient()) {
            com.gtmfissionreactor.client.FuelExchangerRenderer.init();
        }
    }

    private static void createMaterialRegistry(com.gregtechceu.gtceu.api.data.chemical.material.event.MaterialRegistryEvent event) {
        com.gregtechceu.gtceu.api.GTCEuAPI.materialManager.createRegistry(MOD_ID);
    }

    private void registerMaterials(com.gregtechceu.gtceu.api.data.chemical.material.event.MaterialEvent event) {
        ReactorRegistration.registerMaterials();
    }

    private void registerRecipeTypes(com.gregtechceu.gtceu.api.GTCEuAPI.RegisterEvent<net.minecraft.resources.ResourceLocation,
            com.gregtechceu.gtceu.api.recipe.GTRecipeType> event) {
        ReactorRegistration.registerRecipeTypes(event);
    }

    private void registerMachines(com.gregtechceu.gtceu.api.GTCEuAPI.RegisterEvent<net.minecraft.resources.ResourceLocation,
            com.gregtechceu.gtceu.api.machine.MachineDefinition> event) {
        ReactorRegistration.registerMachines(event);
    }

    /**
     * Fuel blocks are carcinogens like GT's uranium: carrying them progresses cancer once a second unless
     * the player wears full protection (GT's "any" hazard). GT's own check only knows its material items,
     * so this repeats it for the fuel blocks. The neutronium absorber and thorium at a quarter strength
     * excepted: thorium is only weakly radioactive.
     */
    private static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        Player player = event.player;
        // Forge's tick event fires for both phases; 1.21.1 used the Post event.
        if (event.phase != TickEvent.Phase.END) return;
        if (player.level().isClientSide || player.tickCount % 20 != 0) return;
        if (!ConfigHolder.INSTANCE.gameplay.hazardsEnabled) return;
        IItemHandler inventory = player.getCapability(ForgeCapabilities.ITEM_HANDLER, null).orElse(null);
        if (inventory == null) return;
        com.gregtechceu.gtceu.api.capability.IMedicalConditionTracker tracker = GTCapabilityHelper.getMedicalConditionTracker(player);
        HazardTrigger trigger = HazardTrigger.ANY;
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            ItemStack stack = inventory.getStackInSlot(slot);
            if (!(stack.getItem() instanceof BlockItem blockItem)) continue;
            if (!(blockItem.getBlock() instanceof FissionFuelBlock fuel) || !fuel.isCarcinogenic()) continue;
            if (trigger.protectionType().isProtected(player)) {
                trigger.protectionType().damageEquipment(player, 1);
            } else {
                tracker.progressCondition(GTMedicalConditions.CARCINOGEN,
                        stack.getCount() * fuel.carcinogenStrength());
            }
        }
    }

    /** Adds the fuel lines (durability cap, durability, heat, loss) right under the item's name. */
    private static void onItemTooltip(ItemTooltipEvent event) {
        if (!(event.getItemStack().getItem() instanceof BlockItem blockItem)) return;
        if (!(blockItem.getBlock() instanceof FissionFuelBlock fuel)) return;
        // Under the name only: what vanilla put after it stays (the enchantment lines of an enchanted block).
        event.getToolTip().addAll(1, fuel.tooltip(event.getItemStack()));
    }

    private static void routeDefaultCreativeTab(RegisterEvent event) {
        var key = event.getRegistryKey();
        if (key == net.minecraft.core.registries.Registries.BLOCK) {
            REGISTRATE.defaultCreativeTab(GTCreativeModeTabs.MATERIAL_BLOCK.getKey());
        } else if (key == net.minecraft.core.registries.Registries.ITEM) {
            REGISTRATE.defaultCreativeTab(GTCreativeModeTabs.MATERIAL_ITEM.getKey());
        } else if (key == net.minecraft.core.registries.Registries.FLUID) {
            REGISTRATE.defaultCreativeTab(GTCreativeModeTabs.MATERIAL_FLUID.getKey());
        }
    }

    private static void buildCreativeTabContents(BuildCreativeModeTabContentsEvent event) {
        // Uranium 233 is handled by routeDefaultCreativeTab (adding it here again crashes the inventory).
        boolean machineTab = event.getTabKey().equals(GTCreativeModeTabs.MACHINE.getKey());
        boolean materialBlockTab = event.getTabKey().equals(GTCreativeModeTabs.MATERIAL_BLOCK.getKey());
        if (!machineTab && !materialBlockTab) return;

        for (ItemLike item : tabItems(machineTab)) {
            boolean alreadyPresent = false;
            for (var entry : event.getEntries()) {
                if (entry.getKey().getItem() == item.asItem()) {
                    alreadyPresent = true;
                    break;
                }
            }
            if (!alreadyPresent) {
                // PARENT_TAB_ONLY: show on the tab's own page but NOT as a "searchable"
                // entry. The vanilla search tab aggregates searchable entries of every tab,
                // and Registrate separately adds our items to that search tab, so making
                // ours searchable makes the two collide ("already exists in the tab's list").
                event.accept(new net.minecraft.world.item.ItemStack(item.asItem()),
                        net.minecraft.world.item.CreativeModeTab.TabVisibility.PARENT_TAB_ONLY);
            }
        }
    }

    /** true = the machine blocks, false = the fuel blocks */
    private static List<ItemLike> tabItems(boolean machineTab) {
        List<ItemLike> items = new ArrayList<>();
        if (machineTab) {
            if (ReactorRegistration.REACTOR_CASING != null) items.add(ReactorRegistration.REACTOR_CASING.getItem());
            if (ReactorRegistration.REACTOR_SMART_CASING != null) items.add(ReactorRegistration.REACTOR_SMART_CASING.getItem());
            if (ReactorRegistration.REACTOR_CONTROLLER != null) items.add(ReactorRegistration.REACTOR_CONTROLLER.getItem());
            if (ReactorRegistration.FUEL_EXCHANGER != null) items.add(ReactorRegistration.FUEL_EXCHANGER.get());
        } else if (ReactorRegistration.FUELS != null) {
            items.addAll(ReactorRegistration.fuelBlockItems());
        }
        return items;
    }
}
