package me.geyserextensionists.geyserdisplayentity;

import me.geyserextensionists.geyserdisplayentity.entity.HiddenFrameEntity;
import me.geyserextensionists.geyserdisplayentity.entity.BlockDisplayEntity;
import me.geyserextensionists.geyserdisplayentity.entity.FurnitureFrameEntity;
import me.geyserextensionists.geyserdisplayentity.entity.ItemDisplayEntity;
import me.geyserextensionists.geyserdisplayentity.entity.SlotDisplayEntity;
import me.geyserextensionists.geyserdisplayentity.entity.FittedTextDisplayEntity;
import me.geyserextensionists.geyserdisplayentity.managers.ConfigManager;
import me.geyserextensionists.geyserdisplayentity.skyhand.HeadLibrary;
import me.geyserextensionists.geyserdisplayentity.skyhand.HeadPack;
import me.geyserextensionists.geyserdisplayentity.skyhand.Maintenance;
import me.geyserextensionists.geyserdisplayentity.skyhand.PackHeads;
import me.geyserextensionists.geyserdisplayentity.skyhand.PackModels;
import me.geyserextensionists.geyserdisplayentity.skyhand.PatientForms;
import me.geyserextensionists.geyserdisplayentity.skyhand.SkinStore;
import me.geyserextensionists.geyserdisplayentity.skyhand.SkullWatch;
import me.geyserextensionists.geyserdisplayentity.util.BlockShapes;
import me.geyserextensionists.geyserdisplayentity.util.DisplayTransforms;
import me.geyserextensionists.geyserdisplayentity.util.EntityUtils;
import me.geyserextensionists.geyserdisplayentity.util.FileConfiguration;
import org.geysermc.event.subscribe.Subscribe;
import org.geysermc.geyser.api.command.Command;
import org.geysermc.geyser.api.command.CommandSource;
import org.geysermc.geyser.api.entity.property.GeyserEntityProperty;
import org.geysermc.geyser.api.event.bedrock.SessionInitializeEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserDefineCommandsEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserDefineCustomSkullsEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserDefineEntitiesEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserDefineEntityPropertiesEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserDefineResourcePacksEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserPostInitializeEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserPreInitializeEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserShutdownEvent;
import org.geysermc.geyser.api.extension.Extension;
import org.geysermc.geyser.api.pack.PackCodec;
import org.geysermc.geyser.api.pack.ResourcePack;
import org.geysermc.geyser.api.pack.option.ResourcePackOption;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.api.util.Identifier;
import org.geysermc.geyser.entity.*;
import org.geysermc.geyser.entity.type.Entity;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.MetadataTypes;
import org.geysermc.mcprotocollib.protocol.data.game.entity.type.EntityType;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class GeyserDisplayEntity implements Extension {

    private static GeyserDisplayEntity extension;

    private ConfigManager configManager;

    private static BedrockEntityDefinition ITEM_DISPLAY_BEDROCK;
    private static BedrockEntityDefinition BLOCK_DISPLAY_BEDROCK;

    private static VanillaEntityType<ItemDisplayEntity> ITEM_DISPLAY;
    private static VanillaEntityType<BlockDisplayEntity> BLOCK_DISPLAY;

    public static final Integer MAX_VALUE = 1000000;
    public static final Integer MIN_VALUE = -1000000;

    private static final String PACK_FILE = "GeyserDisplayEntityPack.mcpack";

    // SkyHand: the player heads Geyser drew (heads.txt), their skins (skins/), and what this start registered of them
    private HeadLibrary heads;
    private PackHeads packHeads;
    private PackModels packModels;
    private SkinStore skins;
    private Maintenance maintenance;
    private volatile Set<String> displayHeadsAtStart = Set.of();
    private volatile Set<String> skullsAtStart = Set.of();
    private long scannedAt;
    private final ScheduledExecutorService saver = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "GeyserDisplayEntity heads");
        thread.setDaemon(true);
        return thread;
    });

    @Subscribe
    public void onLoad(GeyserPreInitializeEvent event) {
        extension = this;
        loadManagers();

        try {
            BlockShapes.load(getClass().getClassLoader());
        } catch (IOException err) {
            logger().error("Couldn't load the block renderer's shapes; block displays fall back to falling blocks", err);
        }
        if (configManager.isDrawItemFrames()) loadDisplayTransforms();

        FileConfiguration config = configManager.getConfig();
        heads = new HeadLibrary(dataFolder().resolve("heads.txt"),
                config.contains("heads.forget-after-days") ? config.getInt("heads.forget-after-days") : 120);
        skins = new SkinStore(dataFolder().resolve("skins"), logger()::warning, heads::forget);
        try {
            logger().info("Player heads remembered: " + heads.load());
        } catch (IOException err) {
            logger().error("Couldn't read heads.txt; heads are noted again as Bedrock players meet them", err);
        }
        Path packHeadsFile = dataFolder().resolve("pack-heads.txt");
        try {
            packHeads = new PackHeads(packHeadsFile, config.contains("restart.heads-between") ? config.getString("restart.heads-between") : null);
            packHeads.load();
        } catch (IOException | RuntimeException err) {
            logger().error("Every start takes the new heads: " + err.getMessage());
            packHeads = new PackHeads(packHeadsFile, null);
        }
        packModels = new PackModels(dataFolder().resolve("models"));
        heads.hashes(HeadLibrary.Kind.DISPLAY).forEach(skins::fetch);
        // before the pack is built: a head already downloaded is in it from this start
        scanHeads();
        try {
            packModels.settle(packHeads.of(HeadLibrary.Kind.DISPLAY) != null);
        } catch (IOException | RuntimeException err) {
            logger().error("Couldn't read the plugins' Bedrock models; what they draw is missing on Bedrock", err);
        }
        saver.scheduleWithFixedDelay(() -> {
            scanHeads();
            saveHeads();
        }, 10, 10, TimeUnit.MINUTES);
    }

    // SkyHand: heads of the models in the folders of heads.scan (config.yml), known before a Bedrock player meets them
    private void scanHeads() {
        FileConfiguration config = configManager.getConfig();
        if (!config.contains("heads.scan")) return;
        long start = System.currentTimeMillis();
        int added = 0;
        for (String folder : config.getStringList("heads.scan")) {
            try {
                List<String> hashes = heads.scan(folder, scannedAt);
                hashes.forEach(skins::fetch);
                added += hashes.size();
            } catch (IOException | RuntimeException err) {
                logger().warning("Couldn't read the heads of " + folder + ": " + err);
            }
        }
        if (added > 0) logger().info("New player heads in the scanned folders: " + added);
        try {
            packModels.scan(config.getStringList("heads.scan"), scannedAt);
        } catch (IOException | RuntimeException err) {
            logger().warning("Couldn't look for Bedrock models in the scanned jars: " + err);
        }
        scannedAt = start;
    }

    private void saveHeads() {
        try {
            if (heads != null) heads.save();
        } catch (IOException | RuntimeException err) {
            logger().warning("Couldn't write heads.txt: " + err);
        }
    }

    /** SkyHand: a head drawn in a display; a new skin is downloaded and its faces go in the pack at the next start. */
    public void noteDisplayHead(String url) {
        String hash = HeadLibrary.hashOf(url);
        if (hash != null && heads != null && heads.note(hash, HeadLibrary.Kind.DISPLAY)) skins.fetch(hash);
    }

    /** SkyHand: heads noted (or models changed) since the start that the next start would take, when it is time for them. */
    private boolean headsWaiting() {
        if (!packHeads.mayTakeNew(LocalDateTime.now())) return false;
        if (packModels.waiting()) return true;
        for (String hash : heads.hashes(HeadLibrary.Kind.SKULL)) {
            if (!skullsAtStart.contains(hash)) return true;
        }
        for (String hash : heads.hashes(HeadLibrary.Kind.DISPLAY)) {
            if (!displayHeadsAtStart.contains(hash) && skins.has(hash)) return true;
        }
        return false;
    }

    // SkyHand: only the restart made for the new heads takes them; any other start gives players the pack they have
    private void beforeRestart() {
        try {
            if (headsWaiting()) packHeads.takeNew();
        } catch (IOException err) {
            logger().warning("Couldn't delete pack-heads.txt, the new heads wait for another day: " + err);
        }
        saveHeads();
    }

    // SkyHand: every remembered head Geyser translates itself (inventories, menus, placed heads) becomes a custom skull
    @Subscribe
    public void onDefineCustomSkulls(GeyserDefineCustomSkullsEvent event) {
        List<String> last = packHeads.of(HeadLibrary.Kind.SKULL);
        List<String> skulls = last != null ? last : heads.hashes(HeadLibrary.Kind.SKULL);
        int registered = 0;
        for (String hash : skulls) {
            try {
                event.register(hash, GeyserDefineCustomSkullsEvent.SkullTextureType.SKIN_HASH);
                registered++;
            } catch (RuntimeException err) {
                logger().warning("Couldn't register the skull " + hash + ": " + err.getMessage());
            }
        }
        skullsAtStart = Set.copyOf(skulls);
        logger().info("Custom skulls registered from the heads Bedrock players saw: " + registered);
    }

    @Subscribe
    public void onPostInitialize(GeyserPostInitializeEvent event) {
        String watch = SkullWatch.install(key -> {
            String hash = HeadLibrary.hashOf(key);
            if (hash != null) heads.note(hash, HeadLibrary.Kind.SKULL);
        });
        if (watch == null) logger().info("Watching the heads Geyser translates (new ones become custom skulls at the next start)");
        else logger().warning("Heads in inventories aren't noted on this Geyser build: " + watch);

        FileConfiguration config = configManager.getConfig();
        maintenance = new Maintenance(new Maintenance.Settings(
                !config.contains("restart.enabled") || config.getBoolean("restart.enabled"),
                config.contains("restart.min-uptime-minutes") ? config.getInt("restart.min-uptime-minutes") : 20,
                config.contains("restart.max-days") ? config.getInt("restart.max-days") : 7,
                !config.contains("updates.enabled") || config.getBoolean("updates.enabled"),
                config.contains("updates.check-hours") ? config.getInt("updates.check-hours") : 6,
                config.contains("updates.api") ? config.getString("updates.api")
                        : "https://download.geysermc.org/v2/projects/geyser/versions/latest/builds/latest"),
                this::headsWaiting, this::beforeRestart, logger()::info, logger()::warning);
        maintenance.start();
    }

    // SkyHand: a window that arrives while the player has the chat open waits instead of being lost (see PatientForms)
    @Subscribe
    public void onSession(SessionInitializeEvent event) {
        String failed = PatientForms.install((GeyserSession) event.connection());
        if (failed != null) logger().warning("Windows sent while the chat is open are lost on this Geyser build: " + failed);
    }

    @Subscribe
    public void onShutdown(GeyserShutdownEvent event) {
        if (maintenance != null) maintenance.stop();
        saver.shutdownNow();
        if (skins != null) skins.stop();
        saveHeads();
    }

    // Written by the Bedrock converter next to the item mappings; copy it into the extension's folder
    private void loadDisplayTransforms() {
        try {
            Path file = dataFolder().resolve("display_transforms.json");
            DisplayTransforms.load(file);
            logger().info(Files.exists(file)
                    ? "Loaded " + DisplayTransforms.size() + " item display transforms for furniture in item frames"
                    : "No display_transforms.json in " + dataFolder() + "; furniture in item frames shows as Geyser frames");
        } catch (IOException err) {
            logger().error("Couldn't load display_transforms.json; furniture in item frames shows as Geyser frames", err);
        }
    }

    @Subscribe
    public void onDefineEntities(GeyserDefineEntitiesEvent event) {
        //TODO loop through entity type hashmap

        ITEM_DISPLAY_BEDROCK = EntityUtils.findOrRegisterCustomDefinition(this, event, Identifier.of("geyser:item_display"));
        BLOCK_DISPLAY_BEDROCK = EntityUtils.findOrRegisterCustomDefinition(this, event, Identifier.of("geyser:block_display"));
        for (PackModels.Model model : packModels.all()) {
            try {
                model.define(EntityUtils.findOrRegisterCustomDefinition(this, event, Identifier.of(model.identifier())));
            } catch (RuntimeException err) {
                logger().warning("Couldn't register the model " + model.identifier() + ": " + err);
            }
        }
    }

    @Subscribe
    public void onEntityPropertiesEvent(GeyserDefineEntityPropertiesEvent event) {
        for (PackModels.Model model : packModels.all()) {
            Identifier identifier = Identifier.of(model.identifier());
            try {
                model.properties().forEach((property, max) -> EntityUtils.registerInteger(event, event.properties(identifier), identifier, property, 0, max, 0));
                logger().info("Model of a plugin: " + identifier);
            } catch (RuntimeException err) {
                model.define(null);
                logger().warning("Couldn't register the properties of " + identifier + ": " + err);
            }
        }
        try {
            registerDisplayProperties(event, Identifier.of("geyser:item_display"));
            registerBlockRigProperties(event, Identifier.of("geyser:item_display"));
            registerDisplayProperties(event, Identifier.of("geyser:block_display"));
            registerBlockRigProperties(event, Identifier.of("geyser:block_display"));

            EntityTypeBase<Entity> entityBase = EntityTypeDefinition.baseBuilder(Entity.class)
                    .addTranslator(MetadataTypes.BYTE, Entity::setFlags)
                    .addTranslator(MetadataTypes.INT, Entity::setAir) // Air/bubbles
                    .addTranslator(MetadataTypes.OPTIONAL_COMPONENT, Entity::setCustomName)
                    .addTranslator(MetadataTypes.BOOLEAN, Entity::setCustomNameVisible)
                    .addTranslator(MetadataTypes.BOOLEAN, Entity::setSilent)
                    .addTranslator(MetadataTypes.BOOLEAN, Entity::setGravity)
                    .addTranslator(MetadataTypes.POSE, (entity, entityMetadata) -> entity.setPose(entityMetadata.getValue()))
                    .addTranslator(MetadataTypes.INT, Entity::setFreezing)
                    .build();

            EntityTypeBase<SlotDisplayEntity> slotDisplayBase = EntityTypeBase.baseInherited(SlotDisplayEntity.class, entityBase)
                    .addTranslator(null) // Interpolation start ticks
                    .addTranslator(MetadataTypes.INT, SlotDisplayEntity::setTransformDuration) // Interpolation duration ID
                    .addTranslator(MetadataTypes.INT, SlotDisplayEntity::setTeleportDuration) // Position/Rotation interpolation duration
                    .addTranslator(MetadataTypes.VECTOR3, SlotDisplayEntity::setTranslation) // Translation
                    .addTranslator(MetadataTypes.VECTOR3, SlotDisplayEntity::setScale) // Scale
                    .addTranslator(MetadataTypes.QUATERNION, SlotDisplayEntity::setLeftRotation) // Left rotation
                    .addTranslator(MetadataTypes.QUATERNION, SlotDisplayEntity::setRightRotation) // Right rotation
                    .addTranslator(MetadataTypes.BYTE, SlotDisplayEntity::setBillboard) // Billboard render constraints
                    .addTranslator(null) // Brightness override
                    .addTranslator(MetadataTypes.FLOAT, SlotDisplayEntity::setViewRange) // View range
                    .addTranslator(null) // Shadow radius
                    .addTranslator(null) // Shadow strength
                    .addTranslator(null) // Width
                    .addTranslator(null) // Height
                    .addTranslator(null) // Glow color override
                    .build();

            // Building a definition registers it (BuiltInJavaRegistries.ENTITY_TYPE): a display that isn't drawn is not built
            // at all and keeps Geyser's own definition
            if (configManager.isDrawBlockDisplays()) {
                BLOCK_DISPLAY = define(VanillaEntityType.inherited(BlockDisplayEntity::new, slotDisplayBase)
                        .type(EntityType.BLOCK_DISPLAY)
                        .height(configManager.getConfig().getFloat("general.height")).width(0.001f)
                        .bedrockDefinition(BLOCK_DISPLAY_BEDROCK)
                        .addTranslator(MetadataTypes.BLOCK_STATE, BlockDisplayEntity::setDisplayedBlockState));
            }

            if (configManager.isDrawItemDisplays()) {
                ITEM_DISPLAY = define(VanillaEntityType.inherited(ItemDisplayEntity::new, slotDisplayBase)
                        .type(EntityType.ITEM_DISPLAY)
                        .height(configManager.getConfig().getFloat("general.height")).width(0.001f)
                        .bedrockDefinition(ITEM_DISPLAY_BEDROCK)
                        .addTranslator(MetadataTypes.ITEM_STACK, ItemDisplayEntity::setDisplayedItem)
                        .addTranslator(MetadataTypes.BYTE, ItemDisplayEntity::setDisplayType));
            }

            logger().info("Drawing item displays: " + configManager.isDrawItemDisplays() + ", block displays: " + configManager.isDrawBlockDisplays());
            if (configManager.isDrawItemFrames()) {
                // MineQuack: the furniture frames replaced Geyser's item frame through the removed registry
                logger().warning("draw.item-frames is not supported on this Geyser build; item frames keep Geyser's behaviour");
            }
        } catch (Throwable err) {
            logger().error("Block and item displays can't be set up on this Geyser build: Bedrock players don't see them until "
                    + "the extension is updated for it", err);
        }

        // SkyHand: Geyser's own text displays, with a distance cap and coloured plates at their Java shape (see FittedTextDisplayEntity).
        // The registry refuses a second definition, so swap the factory of Geyser's one
        try {
            java.lang.reflect.Field factory = EntityTypeDefinition.class.getDeclaredField("factory");
            factory.setAccessible(true);
            factory.set(VanillaEntities.TEXT_DISPLAY, (org.geysermc.geyser.entity.factory.EntityFactory<FittedTextDisplayEntity>) FittedTextDisplayEntity::new);
            logger().info("Text displays: capped distance, coloured plates at their Java shape");
        } catch (Throwable err) {
            logger().warning("Couldn't fit the text displays (Geyser's own text displays kept): " + err);
        }

        // SkyHand: invisible item frames show only their item (see HiddenFrameEntity), same factory swap
        try {
            java.lang.reflect.Field factory = EntityTypeDefinition.class.getDeclaredField("factory");
            factory.setAccessible(true);
            org.geysermc.geyser.entity.factory.EntityFactory<HiddenFrameEntity> frames = HiddenFrameEntity::new;
            factory.set(VanillaEntities.ITEM_FRAME, frames);
            factory.set(VanillaEntities.GLOW_ITEM_FRAME, frames);
            logger().info("Item frames: invisible ones show only their item");
        } catch (Throwable err) {
            logger().warning("Couldn't hide invisible item frames (Geyser's own item frames kept): " + err);
        }

        logger().info("Done");
    }

    /**
     * The builder's own build, in the form this Geyser has: build() (b1316 and later) or build(boolean) (before, true
     * registers the definition). A Geyser build that changes it doesn't need a new build of the extension.
     */
    @SuppressWarnings("unchecked")
    private static <T> T define(Object builder) throws ReflectiveOperationException {
        java.lang.reflect.Method build = null;
        for (java.lang.reflect.Method method : builder.getClass().getMethods()) {
            if (method.getName().equals("build") && method.getParameterCount() == 0
                    && (build == null || EntityTypeDefinition.class.isAssignableFrom(method.getReturnType()))) {
                build = method;
            }
        }
        if (build != null) return (T) build.invoke(builder);
        return (T) builder.getClass().getMethod("build", boolean.class).invoke(builder, true);
    }

    // SkyHand: the pack of the jar with the faces of every remembered head in a display whose skin is here
    @Subscribe
    public void onDefineResourcePacks(GeyserDefineResourcePacksEvent event) {
        Path pack = dataFolder().resolve(PACK_FILE);
        try {
            Files.createDirectories(dataFolder());
            List<String> last = packHeads.of(HeadLibrary.Kind.DISPLAY);
            // only the heads whose skin is here: one that comes later doesn't change this list, so the pack stays the same
            List<String> wanted = last != null ? last : heads.hashes(HeadLibrary.Kind.DISPLAY).stream().filter(skins::has).toList();
            // what this start had: a skin here but unusable doesn't make Geyser restart again and again
            displayHeadsAtStart = Set.copyOf(wanted.stream().filter(skins::has).toList());
            HeadPack.Result built;
            try (InputStream bundled = getClass().getClassLoader().getResourceAsStream(PACK_FILE)) {
                if (bundled == null) {
                    logger().error(PACK_FILE + " is missing from the jar; displays won't render on Bedrock");
                    return;
                }
                built = HeadPack.build(bundled, packModels.packFiles(), wanted, skins::read);
            }
            Path temp = pack.resolveSibling(PACK_FILE + ".tmp");
            Files.write(temp, built.pack());
            Files.move(temp, pack, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            BlockShapes.setHeads(built.heads());
            logger().info("Player heads drawn with their real size and rotation: " + built.heads().size()
                    + (last != null ? ", the same as in the last pack" : ""));
            packHeads.keep(wanted, skullsAtStart.stream().sorted().toList());
        } catch (IOException | RuntimeException err) {
            logger().error("Couldn't add the heads to " + PACK_FILE + "; heads stay upright skulls", err);
            try (InputStream bundled = getClass().getClassLoader().getResourceAsStream(PACK_FILE)) {
                if (bundled == null) return;
                Files.copy(bundled, pack, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException copy) {
                logger().error("Couldn't write " + PACK_FILE, copy);
                return;
            }
        }
        event.register(ResourcePack.create(PackCodec.path(pack)), new ResourcePackOption<?>[0]);
    }

    @Subscribe
    public void onDefineCommand(GeyserDefineCommandsEvent event) {
        event.register(Command.builder(this)
                .name("reload")
                .source(CommandSource.class)
                .playerOnly(false)
                .description("GeyserDisplayEntity Reload Command")
                .permission("geyserdisplayentity.commands.reload")
                .executor((source, command, args) -> {
                    configManager.load();
                    if (configManager.isDrawItemFrames()) loadDisplayTransforms();
                    refreshDisplays();
                    source.sendMessage(configManager.getLang().getString("commands.geyserdisplayentity.reload.successfully-reloaded"));
                })
                .build());
    }

    private void registerDisplayProperties(GeyserDefineEntityPropertiesEvent event, Identifier entityIdentifier) {
        Collection<GeyserEntityProperty<?>> existing = event.properties(entityIdentifier);

        FileConfiguration entityConfig = configManager.getEntityTypesCache().get(entityIdentifier);
        for (Object entityKey : entityConfig.getConfigurationSection("properties").getRootNode().childrenMap().keySet()) {
            String entityString = entityKey.toString();
            FileConfiguration propertyConfig = entityConfig.getConfigurationSection("properties." + entityString);

            String propertyType = propertyConfig.getString("property-type");

            if (propertyType.equals("integer")) {
                EntityUtils.registerInteger(event, existing, entityIdentifier, propertyConfig.getString("id"), propertyConfig.getInt("min-value"), propertyConfig.getInt("max-value"), propertyConfig.getInt("default-value"));
            } else if (propertyType.equals("float")) {
                EntityUtils.registerFloat(event, existing, entityIdentifier, propertyConfig.getString("id"), propertyConfig.getInt("min-value"), propertyConfig.getInt("max-value"), propertyConfig.getFloat("default-value"));
            }
        }
    }

    // Properties of the block cube, which draws vanilla blocks with the full Java transform. Registered in code
    // rather than the Entities/*.yml files, which existing installs never re-copy. Bedrock allows 32 per entity:
    // these come to 29 on block displays and 30 on item displays with the yml ones
    private void registerBlockRigProperties(GeyserDefineEntityPropertiesEvent event, Identifier entityIdentifier) {
        Collection<GeyserEntityProperty<?>> existing = event.properties(entityIdentifier);

        // Only item displays switch between the item rig and the block cube
        if (entityIdentifier.equals(Identifier.of("geyser:item_display"))) {
            EntityUtils.registerInteger(event, existing, entityIdentifier, ItemDisplayEntity.BLOCK_MODE, 0, 1, 0);
        }
        EntityUtils.registerFloat(event, existing, entityIdentifier, ItemDisplayEntity.RIGHT_ROTATION_X, MIN_VALUE, MAX_VALUE, 0F);
        EntityUtils.registerFloat(event, existing, entityIdentifier, ItemDisplayEntity.RIGHT_ROTATION_Y, MIN_VALUE, MAX_VALUE, 0F);
        EntityUtils.registerFloat(event, existing, entityIdentifier, ItemDisplayEntity.RIGHT_ROTATION_Z, MIN_VALUE, MAX_VALUE, 0F);
        EntityUtils.registerInteger(event, existing, entityIdentifier, ItemDisplayEntity.MODEL, 0, MAX_VALUE, 0);
        EntityUtils.registerInteger(event, existing, entityIdentifier, ItemDisplayEntity.TEXTURE, 0, MAX_VALUE, 0);
        EntityUtils.registerInteger(event, existing, entityIdentifier, ItemDisplayEntity.BLEND, 0, 1, 0);
    }

    // Apply the reloaded settings to displays already in view
    private void refreshDisplays() {
        for (GeyserSession session : GeyserImpl.getInstance().getSessionManager().getAllSessions()) {
            session.executeInEventLoop(() -> {
                for (Entity entity : session.getEntityCache().getEntitiesUnsafe().values()) {
                    if (entity instanceof ItemDisplayEntity display) display.refresh();
                }
            });
        }
    }

    private void loadManagers() {
        this.configManager = new ConfigManager(this);
    }

    public static BedrockEntityDefinition itemDisplayDefinition() {
        return ITEM_DISPLAY_BEDROCK;
    }

    public static GeyserDisplayEntity getExtension() {
        return extension;
    }

    public ConfigManager getConfigManager() {
        return configManager;
    }
}
