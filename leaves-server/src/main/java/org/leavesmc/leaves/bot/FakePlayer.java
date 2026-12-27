// Ported from fabric-carpet @9c1bec181eebae1cd8fbab3e1872bb6cd8139071 (MIT)
// https://github.com/gnembon/fabric-carpet (branch 26.1)
package org.leavesmc.leaves.bot;

import com.google.common.collect.ImmutableMultimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundRotateHeadPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.syncher.SynchedEntityData;
import org.bukkit.Bukkit;
import org.leavesmc.leaves.LeavesLogger;
import org.leavesmc.leaves.plugin.MinecraftInternalPlugin;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerPlayerConnection;
import net.minecraft.server.players.OldUsersConverter;
import net.minecraft.util.Mth;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import org.leavesmc.leaves.bot.gui.FakePlayerGuiManager;
import org.leavesmc.leaves.bot.item.FakePlayerAutoFish;
import org.leavesmc.leaves.bot.item.FakePlayerAutoReplaceTool;
import org.leavesmc.leaves.bot.storage.BotCommand;
import org.leavesmc.leaves.bot.storage.FakePlayerResidentManager;
import org.leavesmc.leaves.bot.storage.SavedBotEntry;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

@SuppressWarnings("EntityConstructor")
public class FakePlayer extends ServerPlayer
{
    private static final Set<String> spawning = ConcurrentHashMap.newKeySet();

    static {
        FakePlayerGuiManager.init();
        FakePlayerResidentManager.init();
    }

    public Runnable fixStartingPosition = () -> {};
    public boolean isAShadow;
    public int notSleepTicks; // Sapling - fake player insomnia counter (Leaves spawn-phantom)
    public UUID creatorUuid; // Sapling - player that created/owns this bot
    public String creatorName;
    public UUID quotaOwnerUuid; // Sapling - player whose active bot limit this instance occupies
    public UUID controllerUuid; // Sapling - player who summoned or last controlled this bot
    public String controllerName;

    public void setController(@org.jspecify.annotations.Nullable ServerPlayer controller) {
        if (controller != null) {
            this.controllerUuid = controller.getUUID();
            this.controllerName = controller.getGameProfile().name();
        }
    }

    // Returns true if it was successful, false if couldn't spawn due to the player not existing in Mojang servers
    public static boolean createFake(String username, MinecraftServer server, Vec3 pos, double yaw, double pitch, ResourceKey<Level> dimensionId, GameType gamemode, boolean flying)
    {
        return createFake(username, username, null, server, pos, yaw, pitch, dimensionId, gamemode, flying);
    }

    /**
     * Sapling - {@code skinName} is the raw name used for the Mojang skin lookup (Leaves naming:
     * the visible name may carry a prefix/suffix while the skin account is the raw name).
     */
    public static boolean createFake(String username, String skinName, MinecraftServer server, Vec3 pos, double yaw, double pitch, ResourceKey<Level> dimensionId, GameType gamemode, boolean flying)
    {
        return createFake(username, skinName, null, server, pos, yaw, pitch, dimensionId, gamemode, flying);
    }

    /**
     * Sapling - {@code creator} is the player who issued the spawn command (per-player bot limit);
     * null for console/command-block spawns.
     */
    public static boolean createFake(String username, String skinName, ServerPlayer creator, MinecraftServer server, Vec3 pos, double yaw, double pitch, ResourceKey<Level> dimensionId, GameType gamemode, boolean flying)
    {
        if (!BotSettings.isEnabled()) {
            return false;
        }
        //prolly half of that crap is not necessary, but it works
        ServerLevel worldIn = server.getLevel(dimensionId);
        server.services().nameToIdCache().resolveOfflineUsers(false);
        GameProfile gameprofile;

            UUID uuid = OldUsersConverter.convertMobOwnerIfNecessary(server, username);
            //NameAndId res = server.services().nameToIdCache().get(username).orElseThrow(); //findByName  .orElse(null)
            if (uuid == null && BotSettings.allowSpawningOfflinePlayers()) {
                server.services().nameToIdCache().resolveOfflineUsers(server.isDedicatedServer() && server.usesAuthentication());
                uuid = UUIDUtil.createOfflinePlayerUUID(username);
            }
            if (uuid == null) {
                return false; // no uuid, no player
            }
            gameprofile = new GameProfile(uuid, username);


        //GameProfile finalGP = gameprofile;

        // We need to mark this player as spawning so that we do not
        // try to spawn another player with the name while the profile
        // is being fetched - preventing multiple players spawning
        String name = gameprofile.name();
        spawning.add(name);

        CompletableFuture<ProfileAndSkin> profileFuture = fetchGameProfile(server, gameprofile.id())
            .thenApply(profile -> new ProfileAndSkin(profile, null));
        if (BotSettings.useSkinCache())
        {
            // Sapling - restored Leaves skin cache: resolve Mojang textures async and attach them
            profileFuture = profileFuture.thenCombine(MojangAPI.getSkinAsync(skinName),
                (profileAndSkin, skin) -> new ProfileAndSkin(profileAndSkin.profile(), skin));
        }
        profileFuture.whenCompleteAsync((profileAndSkin, t) -> {
            try {
                if (t != null || !server.isRunning() || server.isStopped() || !BotSettings.isEnabled())
                {
                    return;
                }

                GameProfile current;
                if (profileAndSkin == null || profileAndSkin.profile().name().isEmpty()) {
                    current = gameprofile;
                }
                else {
                    current = profileAndSkin.profile();
                }
                // Sapling - apply the cached skin to whichever profile is used (offline resolution can be empty)
                if (profileAndSkin != null && profileAndSkin.skin() != null) {
                    current = withSkin(current, profileAndSkin.skin());
                }

                ServerLevel targetWorld = server.getLevel(dimensionId);
                if (targetWorld == null
                    || server.getPlayerList().getPlayerByName(current.name()) != null
                    || server.getPlayerList().getPlayerByName(gameprofile.name()) != null
                    || server.getPlayerList().getPlayer(current.id()) != null)
                {
                    return;
                }

                FakePlayer instance = new FakePlayer(server, targetWorld, current, ClientInformation.createDefault(), false);
                SavedBotEntry savedEntry = BotCommand.getSavedBot(server, current.name());
                FakePlayerDataPersistence.PersistedState persistedState = FakePlayerDataPersistence.inspect(server, instance.nameAndId());
                if (creator != null && savedEntry == null) {
                    if (persistedState.kind() == FakePlayerDataPersistence.Kind.REAL_PLAYER
                        && BotSettings.restrictToCreator()
                        && !creator.getUUID().equals(current.id())
                        && !PlayerPermissions.canActionReal(creator.createCommandSourceStack())) {
                        return;
                    }
                    if (persistedState.kind() == FakePlayerDataPersistence.Kind.FAKE_LOCKED
                        && !FakePlayerAccess.canControlOffline(
                            creator.createCommandSourceStack(), server, current.name(), current.id(), persistedState
                        )) {
                        return;
                    }
                }
                FakePlayerResidentManager.clearExplicitRemovalTracking(current.name(), current.id());

                if (savedEntry != null && savedEntry.creatorUuid().isPresent()) {
                    instance.creatorUuid = savedEntry.creatorUuid().get();
                    instance.creatorName = savedEntry.creatorName().orElse(null);
                } else if (persistedState.kind() == FakePlayerDataPersistence.Kind.FAKE_LOCKED) {
                    instance.creatorUuid = persistedState.creatorUuid();
                    instance.creatorName = persistedState.creatorName();
                } else {
                    instance.creatorUuid = creator == null ? null : creator.getUUID();
                    instance.creatorName = creator == null ? null : creator.getGameProfile().name();
                }
                instance.quotaOwnerUuid = creator == null ? instance.creatorUuid : creator.getUUID();
                if (creator != null) {
                    instance.setController(creator);
                } else {
                    instance.controllerUuid = instance.creatorUuid;
                    instance.controllerName = instance.creatorName;
                }
                instance.fixStartingPosition = () -> instance.snapTo(pos.x, pos.y, pos.z, (float) yaw, (float) pitch);
                server.getPlayerList().placeNewPlayer(new FakeClientConnection(PacketFlow.SERVERBOUND), instance, new CommonListenerCookie(current, 0, instance.clientInformation(), false, null, new java.util.HashSet<>(), new io.papermc.paper.util.KeepAlive()));
                loadPlayerData(instance);
                instance.stopRiding(); // otherwise the created fake player will be on the vehicle
                instance.teleportTo(targetWorld, pos.x, pos.y, pos.z, Set.of(), (float) yaw, (float) pitch, true);
                instance.setHealth(20.0F);
                instance.unsetRemoved();
                instance.getAttribute(Attributes.STEP_HEIGHT).setBaseValue(0.6F);
                instance.gameMode.changeGameModeForPlayer(gamemode, org.bukkit.event.player.PlayerGameModeChangeEvent.Cause.UNKNOWN, null);
                server.getPlayerList().broadcastAll(new ClientboundRotateHeadPacket(instance, (byte) (instance.yHeadRot * 256 / 360)), dimensionId);//instance.dimension);
                server.getPlayerList().broadcastAll(ClientboundEntityPositionSyncPacket.of(instance), dimensionId);//instance.dimension);
                //instance.world.getChunkManager(). updatePosition(instance);
                instance.entityData.set(DATA_PLAYER_MODE_CUSTOMISATION, (byte) 0x7f); // show all model layers (incl. capes)
                instance.getAbilities().flying = flying;
                BotSettings.applySimulationDistance(instance);
                instance.renderData();
            } finally {
                // Always remove the name, even if exception occurs
                spawning.remove(name);
            }
        }, server);
        return true;
    }

    private record ProfileAndSkin(GameProfile profile, String[] skin) {
    }

    /** Sapling - attach the cached Mojang textures property to an immutable authlib GameProfile. */
    private static GameProfile withSkin(GameProfile profile, String[] skin) {
        if (skin == null || skin.length < 2) {
            return profile;
        }
        ImmutableMultimap.Builder<String, Property> builder = ImmutableMultimap.builder();
        builder.putAll(profile.properties());
        builder.put("textures", new Property("textures", skin[0], skin[1]));
        GameProfile profileWithSkin = new GameProfile(profile.id(), profile.name(), new PropertyMap(builder.build()));
        return profileWithSkin;
    }

    private static CompletableFuture<GameProfile> fetchGameProfile(MinecraftServer server, final UUID name) {
        final ResolvableProfile resolvableProfile = ResolvableProfile.createUnresolved(name);
        return resolvableProfile.resolveProfile(server.services().profileResolver());
    }

    private static void loadPlayerData(FakePlayer player)
    {
        try (ProblemReporter.ScopedCollector scopedCollector = new ProblemReporter.ScopedCollector(player.problemPath(), LeavesLogger.LOGGER))
        {
            Optional<ValueInput> optional = player.level().getServer().getPlayerList().loadPlayerData(player.nameAndId()).map((compoundTag) -> TagValueInput.create(scopedCollector, player.registryAccess(), compoundTag));
            optional.ifPresent( valueInput -> {
                player.load(valueInput);
                player.loadAndSpawnEnderPearls(valueInput);
                player.loadAndSpawnParentVehicle(valueInput);
            });
        }
    }

    public static FakePlayer createShadow(MinecraftServer server, ServerPlayer player)
    {
        player.connection.disconnect(Component.translatable("multiplayer.disconnect.duplicate_login"));
        ServerLevel worldIn = player.level();//.getWorld(player.dimension);
        GameProfile gameprofile = player.getGameProfile();
        FakePlayerResidentManager.clearExplicitRemovalTracking(gameprofile.name(), gameprofile.id());
        FakePlayer playerShadow = new FakePlayer(server, worldIn, gameprofile, player.clientInformation(), true);
        playerShadow.creatorUuid = player.getUUID();
        playerShadow.creatorName = player.getGameProfile().name();
        playerShadow.setController(player);
        playerShadow.setChatSession(player.getChatSession());
        server.getPlayerList().placeNewPlayer(new FakeClientConnection(PacketFlow.SERVERBOUND), playerShadow, new CommonListenerCookie(gameprofile, 0, player.clientInformation(), true, null, new java.util.HashSet<>(), new io.papermc.paper.util.KeepAlive()));
        loadPlayerData(playerShadow);

        playerShadow.setHealth(player.getHealth());
        playerShadow.connection.teleport(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot());
        playerShadow.gameMode.changeGameModeForPlayer(player.gameMode.getGameModeForPlayer(), org.bukkit.event.player.PlayerGameModeChangeEvent.Cause.UNKNOWN, null);
        playerShadow.actionPack.copyFrom(player.actionPack);
        // this might create problems if a player logs back in...
        playerShadow.getAttribute(Attributes.STEP_HEIGHT).setBaseValue(0.6F);
        playerShadow.entityData.set(DATA_PLAYER_MODE_CUSTOMISATION, player.getEntityData().get(DATA_PLAYER_MODE_CUSTOMISATION));


        server.getPlayerList().broadcastAll(new ClientboundRotateHeadPacket(playerShadow, (byte) (player.yHeadRot * 256 / 360)), playerShadow.level().dimension());
        server.getPlayerList().broadcastAll(new ClientboundPlayerInfoUpdatePacket(ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER, playerShadow));
        //player.world.getChunkManager().updatePosition(playerShadow);
        playerShadow.getAbilities().flying = player.getAbilities().flying;
        BotSettings.applySimulationDistance(playerShadow);
        playerShadow.renderData();
        return playerShadow;
    }

    public static FakePlayer respawnFake(MinecraftServer server, ServerLevel level, GameProfile profile, ClientInformation cli)
    {
        return new FakePlayer(server, level, profile, cli, false);
    }

    public static boolean isSpawningPlayer(String username)
    {
        if (username == null) {
            return false;
        }
        if (spawning.contains(username)) {
            return true;
        }
        for (String pending : spawning) {
            if (pending.equalsIgnoreCase(username)) {
                return true;
            }
        }
        return false;
    }

    public static void clearSpawning()
    {
        spawning.clear();
    }

    public static int spawningCount()
    {
        return spawning.size();
    }

    private FakePlayer(MinecraftServer server, ServerLevel worldIn, GameProfile profile, ClientInformation cli, boolean shadow)
    {
        super(server, worldIn, profile, cli);
        this.isAShadow = shadow;
        // Sapling - restored Leaves skip-sleep-check: fake players count as sleeping without a bed
        this.fauxSleeping = BotSettings.skipSleepCheck();
    }

    @Override
    public void onEquipItem(final EquipmentSlot slot, final ItemStack previous, final ItemStack stack)
    {
        if (!isUsingItem()) super.onEquipItem(slot, previous, stack);
    }

    @Override
    public void kill(ServerLevel level)
    {
        kill(Messenger.s("Killed"));
    }

    public void kill(Component reason)
    {
        shakeOff();
        FakePlayerGuiManager.remove(this);
        FakePlayerAutoReplaceTool.remove(this);
        FakePlayerAutoFish.remove(this);

        if (reason.getContents() instanceof TranslatableContents text && text.getKey().equals("multiplayer.disconnect.duplicate_login")) {
            FakePlayerResidentManager.onFakePlayerRemovedExplicitly(this);
            this.connection.onDisconnect(new DisconnectionDetails(reason));
        } else {
            this.level().getServer().schedule(new TickTask(this.level().getServer().getTickCount(), () -> {
                this.connection.onDisconnect(new DisconnectionDetails(reason));
            }));
        }
    }

    @Override
    public void tick()
    {
        if (this.isAlive())
        {
            FakePlayerAutoReplaceTool.tick(this);
            FakePlayerGuiManager.tick(this);

            double regenAmount = BotSettings.regenAmount();
            if (regenAmount > 0.0 && this.level().getServer().getTickCount() % 20 == 0)
            {
                float heal = (float) (regenAmount * 20.0);
                this.setHealth(Math.min(this.getHealth() + heal, this.getMaxHealth()));
            }
        }
        // Sapling - restored Leaves spawn-phantom: accumulate insomnia while not resting
        if (BotSettings.spawnPhantom())
        {
            this.notSleepTicks++;
        }
        if (this.isSleeping() && this.sleepCounter > 100)
        {
            this.notSleepTicks = 0;
        }
        if (this.level().getServer().getTickCount() % 10 == 0)
        {
            this.connection.resetPosition();
            this.level().getChunkSource().move(this);
        }
        ServerLevel prevLevel = this.level();
        double prevX = this.getX();
        double prevY = this.getY();
        double prevZ = this.getZ();
        float prevYRot = this.getYRot();
        float prevXRot = this.getXRot();
        try
        {
            super.tick();
            this.doTick();
        }
        catch (NullPointerException ignored)
        {
            // happens with that paper port thingy - not sure what that would fix, but hey
            // the game not gonna crash violently.
        }
        this.dispatchBukkitMoveEventIfNeeded(prevLevel, prevX, prevY, prevZ, prevYRot, prevXRot);
    }

    private void dispatchBukkitMoveEventIfNeeded(
        ServerLevel prevLevel,
        double prevX,
        double prevY,
        double prevZ,
        float prevYRot,
        float prevXRot
    ) {
        if (org.bukkit.event.player.PlayerMoveEvent.getHandlerList().getRegisteredListeners().length == 0
            || org.bukkit.Bukkit.getServer() == null
            || !this.isAlive()
            || this.isRemoved()
            || this.level() != prevLevel) {
            return;
        }
        double dx = this.getX() - prevX;
        double dy = this.getY() - prevY;
        double dz = this.getZ() - prevZ;
        double distSq = dx * dx + dy * dy + dz * dz;
        float deltaAngle = Math.abs(Mth.wrapDegrees(prevYRot - this.getYRot()))
            + Math.abs(Mth.wrapDegrees(prevXRot - this.getXRot()));
        if (distSq <= (1.0D / 65536.0D) && deltaAngle <= 10.0F) {
            return;
        }

        org.bukkit.World bukkitWorld = prevLevel.getWorld();
        org.bukkit.craftbukkit.entity.CraftPlayer craftPlayer = this.getBukkitEntity();
        org.bukkit.Location from = new org.bukkit.Location(bukkitWorld, prevX, prevY, prevZ, prevYRot, prevXRot);
        org.bukkit.Location to = new org.bukkit.Location(
            bukkitWorld, this.getX(), this.getY(), this.getZ(), this.getYRot(), this.getXRot()
        );
        org.bukkit.Location oldTo = to.clone();
        org.bukkit.event.player.PlayerMoveEvent moveEvent =
            new org.bukkit.event.player.PlayerMoveEvent(craftPlayer, from, to);
        org.bukkit.Bukkit.getPluginManager().callEvent(moveEvent);

        if (moveEvent.isCancelled()) {
            this.absSnapTo(prevX, prevY, prevZ, prevYRot, prevXRot);
            Vec3 vel = this.getDeltaMovement();
            this.setDeltaMovement(0.0D, Math.min(0.0D, vel.y), 0.0D);
            this.connection.resetPosition();
            this.level().getChunkSource().move(this);
        } else if (!oldTo.equals(moveEvent.getTo())) {
            craftPlayer.teleport(moveEvent.getTo(), org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.PLUGIN);
        }
    }

    @Override
    public boolean startRiding(Entity entityToRide, boolean force, boolean sendEventAndTriggers) {
        if (super.startRiding(entityToRide, force, sendEventAndTriggers)) {
            // from ClientPacketListener.handleSetEntityPassengersPacket
            if (entityToRide instanceof AbstractBoat) {
                this.yRotO = entityToRide.getYRot();
                this.setYRot(entityToRide.getYRot());
                this.setYHeadRot(entityToRide.getYRot());
            }
            return true;
        } else {
            return false;
        }
    }

    private void shakeOff()
    {
        if (getVehicle() instanceof Player) stopRiding();
        for (Entity passenger : getIndirectPassengers())
        {
            if (passenger instanceof Player) passenger.stopRiding();
        }
    }

    @Override
    public InteractionResult interact(final Player player, final InteractionHand hand, final Vec3 location)
    {
        InteractionResult guiResult = FakePlayerGuiManager.handleInteract(this, player, hand);
        if (guiResult != InteractionResult.PASS)
        {
            return guiResult;
        }
        return super.interact(player, hand, location);
    }

    @Override
    public void die(DamageSource cause)
    {
        FakePlayerResidentManager.onFakePlayerRemovedExplicitly(this);
        FakePlayerGuiManager.remove(this);
        FakePlayerAutoFish.remove(this);
        FakePlayerAutoReplaceTool.remove(this);
        shakeOff();
        super.die(cause);
        setHealth(20);
        this.foodData = new FoodData();
        kill(this.getCombatTracker().getDeathMessage());
    }

    @Override
    public String getIpAddress()
    {
        return "127.0.0.1";
    }

    @Override
    public boolean allowsListing() {
        return BotSettings.allowListingFakePlayers();
    }

    public boolean hasStoredItems() {
        return !this.getInventory().isEmpty()
            || !this.getEnderChestInventory().isEmpty()
            || (this.containerMenu != null && !this.containerMenu.getCarried().isEmpty());
    }

    @Override
    protected void addAdditionalSaveData(ValueOutput output) {
        super.addAdditionalSaveData(output);
        FakePlayerDataPersistence.writeFakePlayerNbt(this, output);
    }

    @Override
    public ServerPlayer teleport(TeleportTransition serverLevel)
    {
        super.teleport(serverLevel);
        if (wonGame) {
            ServerboundClientCommandPacket p = new ServerboundClientCommandPacket(ServerboundClientCommandPacket.Action.PERFORM_RESPAWN);
            connection.handleClientCommand(p);
        }

        // If above branch was taken, *this* has been removed and replaced, the new instance has been set
        // on 'our' connection (which is now theirs, but we still have a ref).
        if (connection.player.isChangingDimension()) {
            connection.player.hasChangedDimension();
        }
        return connection.player;
    }

    // Sapling start - restored Leaves always-send-data (send fake-player entity packets beyond tracking range)
    public boolean needSendFakeData(ServerPlayer viewer)
    {
        if (!BotSettings.alwaysSendData() || viewer == null || viewer == this || viewer instanceof FakePlayer) {
            return false;
        }
        if (this.isRemoved() || viewer.isRemoved() || viewer.level() != this.level()) {
            return false;
        }
        if (!viewer.getBukkitEntity().canSee(this.getBukkitEntity())) {
            return false;
        }
        ChunkMap.TrackedEntity entityTracker = this.level().getChunkSource().chunkMap.entityMap.get(this.getId());
        return entityTracker != null && !entityTracker.seenBy.contains(viewer.connection);
    }

    public void sendFakeDataIfNeed(ServerPlayer viewer, boolean login)
    {
        if (needSendFakeData(viewer)) {
            this.sendFakeData(viewer.connection, login);
        }
    }

    public void sendFakeData(ServerPlayerConnection playerConnection, boolean login)
    {
        ChunkMap.TrackedEntity entityTracker = this.level().getChunkSource().chunkMap.entityMap.get(this.getId());
        if (entityTracker == null) {
            return;
        }

        playerConnection.send(new ClientboundAddEntityPacket(
            this.getId(),
            this.getUUID(),
            this.trackingPosition().x(),
            this.trackingPosition().y(),
            this.trackingPosition().z(),
            this.getXRot(),
            this.getYRot(),
            this.getType(),
            0,
            this.getDeltaMovement(),
            this.getYHeadRot()
        ));
        List<SynchedEntityData.DataValue<?>> nonDefaultValues = this.getEntityData().getNonDefaultValues();
        if (nonDefaultValues != null && !nonDefaultValues.isEmpty()) {
            playerConnection.send(new ClientboundSetEntityDataPacket(this.getId(), nonDefaultValues));
        }
        if (login) {
            Bukkit.getScheduler().runTaskLater(
                MinecraftInternalPlugin.INSTANCE,
                () -> {
                    if (!this.isRemoved() && playerConnection.getPlayer().level() == this.level()) {
                        playerConnection.send(new ClientboundRotateHeadPacket(this, Mth.packDegrees(this.getYHeadRot())));
                    }
                },
                10L
            );
        } else {
            playerConnection.send(new ClientboundRotateHeadPacket(this, Mth.packDegrees(this.getYHeadRot())));
        }
    }

    public void renderData()
    {
        if (!BotSettings.alwaysSendData()) {
            return;
        }
        for (ServerPlayer viewer : this.level().players()) {
            this.sendFakeDataIfNeed(viewer, false);
        }
    }

    public void syncDistantPosition()
    {
        if (!BotSettings.alwaysSendData() || this.isRemoved()) {
            return;
        }
        ChunkMap.TrackedEntity entityTracker = this.level().getChunkSource().chunkMap.entityMap.get(this.getId());
        if (entityTracker == null) {
            return;
        }
        ClientboundEntityPositionSyncPacket posPacket = ClientboundEntityPositionSyncPacket.of(this);
        ClientboundRotateHeadPacket headPacket = new ClientboundRotateHeadPacket(this, Mth.packDegrees(this.getYHeadRot()));
        for (ServerPlayer viewer : this.level().players()) {
            if (viewer == this || viewer instanceof FakePlayer || viewer.isRemoved()) {
                continue;
            }
            if (!entityTracker.seenBy.contains(viewer.connection) && viewer.getBukkitEntity().canSee(this.getBukkitEntity())) {
                viewer.connection.send(posPacket);
                viewer.connection.send(headPacket);
            }
        }
    }

    public void removeDistantFakeData()
    {
        ChunkMap.TrackedEntity entityTracker = this.level().getChunkSource().chunkMap.entityMap.get(this.getId());
        ClientboundRemoveEntitiesPacket removePacket = new ClientboundRemoveEntitiesPacket(this.getId());
        for (ServerPlayer viewer : this.level().players()) {
            if (viewer == this || viewer instanceof FakePlayer || viewer.isRemoved()) {
                continue;
            }
            if (entityTracker == null || !entityTracker.seenBy.contains(viewer.connection)) {
                viewer.connection.send(removePacket);
            }
        }
    }

    public static void sendAllFakeDataTo(ServerPlayer viewer, boolean login)
    {
        if (!BotSettings.isEnabled() || !BotSettings.alwaysSendData() || viewer == null || viewer instanceof FakePlayer) {
            return;
        }
        for (ServerPlayer candidate : viewer.level().players()) {
            if (candidate instanceof FakePlayer fake) {
                fake.sendFakeDataIfNeed(viewer, login);
            }
        }
    }
    // Sapling end - restored Leaves always-send-data
}
