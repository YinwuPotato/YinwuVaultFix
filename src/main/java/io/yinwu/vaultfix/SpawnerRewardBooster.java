package io.yinwu.vaultfix;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.trialspawner.TrialSpawner;
import net.minecraft.world.level.block.entity.TrialSpawnerBlockEntity;
import net.minecraft.world.level.block.entity.trialspawner.TrialSpawnerState;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * 不祥试炼刷怪笼奖励倍率。
 *
 * <p>原版机制（代码实证 {@code TrialSpawnerState#tickAndGetNext}）：刷怪笼被打完后，对
 * {@code TrialSpawnerStateData.detectedPlayers} 里**每个玩家**各调用一次
 * {@code TrialSpawner#ejectReward}，也就是"一个玩家一份奖励"。
 *
 * <p>这里在刷怪笼刚进入 {@code EJECTING_REWARD} 时，按"让它变成不祥的那个玩家"喝下的
 * **不祥之瓶等级**，额外再调 {@code ejectReward} 若干次：额外次数 = 参与人数 × (倍率 - 1)。
 *
 * <p>为什么不能用 Trial Omen 的等级：原版把 Bad Omen 转成 Trial Omen 后固定是 1 级，瓶子等级
 * 只影响持续时间（实测验证）。所以等级要在**喝瓶子那一刻**从物品组件
 * {@code DataComponents.OMINOUS_BOTTLE_AMPLIFIER}（0-4）读出来并记住。
 *
 * <p>Folia：扫描跑在**玩家自己的区域线程**上（{@code player.getScheduler()}），刷怪笼方块实体
 * 的状态读取与 {@code ejectReward} 调用都在同一线程，不会跨区。
 */
final class SpawnerRewardBooster implements Listener {

    private final JavaPlugin plugin;
    private final boolean enabled;
    /** byLevel[i] = 瓶子等级 i 的倍率（i 从 0 开始，0 表示没记录）。 */
    private final int[] byLevel;
    /** 玩家喝下的不祥之瓶等级（1-5）；Trial Omen 消失时清掉。 */
    private final Map<UUID, Integer> bottleLevel = new ConcurrentHashMap<>();
    /** 每个刷怪笼上一次看到的状态，用于识别"刚进入 EJECTING_REWARD"。 */
    private final Map<String, TrialSpawnerState> lastState = new ConcurrentHashMap<>();

    SpawnerRewardBooster(JavaPlugin plugin, boolean enabled, int[] byLevel) {
        this.plugin = plugin;
        this.enabled = enabled;
        this.byLevel = byLevel;
    }

    boolean enabled() {
        return this.enabled;
    }

    // ------------------------------------------------------------ 喝瓶子记等级

    @EventHandler(ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent event) {
        if (!this.enabled || event.getItem().getType() != Material.OMINOUS_BOTTLE) {
            return;
        }
        int amplifier = bottleAmplifier(event.getItem());
        if (amplifier >= 0) {
            this.bottleLevel.put(event.getPlayer().getUniqueId(), amplifier + 1);
        }
    }

    /** Trial Omen 消失 = 这次"不祥机缘"结束，清掉记录，避免影响下一瓶。 */
    @EventHandler
    public void onEffectRemoved(EntityPotionEffectEvent event) {
        if (!this.enabled || event.getAction() != EntityPotionEffectEvent.Action.REMOVED) {
            return;
        }
        PotionEffect previous = event.getOldEffect();
        if (previous == null || !PotionEffectType.TRIAL_OMEN.equals(previous.getType())) {
            return;
        }
        if (event.getEntity() instanceof Player player) {
            this.bottleLevel.remove(player.getUniqueId());
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        this.bottleLevel.remove(event.getPlayer().getUniqueId());
    }

    /** 读瓶子物品的 {@code OMINOUS_BOTTLE_AMPLIFIER}（0-4）；读不到返回 -1。 */
    private static int bottleAmplifier(ItemStack item) {
        try {
            var nms = org.bukkit.craftbukkit.inventory.CraftItemStack.asNMSCopy(item);
            var component = nms.get(net.minecraft.core.component.DataComponents.OMINOUS_BOTTLE_AMPLIFIER);
            return component == null ? -1 : component.value();
        } catch (Throwable ignored) {
            return -1;
        }
    }

    // ------------------------------------------------------------ 玩家附近的刷怪笼扫描

    /** 每个玩家一个小任务：每 20 tick 扫一次他周围 5x5 区块里的试炼刷怪笼。 */
    @EventHandler
    public void onJoin(org.bukkit.event.player.PlayerJoinEvent event) {
        if (!this.enabled) {
            return;
        }
        Player player = event.getPlayer();
        player.getScheduler().runAtFixedRate(this.plugin, task -> {
            try {
                scan(player);
            } catch (Throwable throwable) {
                // 单个 tick 失败不影响后续
            }
        }, null, 20L, 20L);
    }

    private void scan(Player player) {
        if (!player.isOnline()) {
            return;
        }
        World world = player.getWorld();
        int centerX = player.getLocation().getBlockX() >> 4;
        int centerZ = player.getLocation().getBlockZ() >> 4;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                int chunkX = centerX + dx;
                int chunkZ = centerZ + dz;
                if (!world.isChunkLoaded(chunkX, chunkZ)) {
                    continue;
                }
                for (BlockState state : world.getChunkAt(chunkX, chunkZ).getTileEntities()) {
                    if (state.getType() == Material.TRIAL_SPAWNER) {
                        handleSpawner(state);
                    }
                }
            }
        }
    }

    private void handleSpawner(BlockState state) {
        if (!(state instanceof org.bukkit.block.TrialSpawner bukkitSpawner) || !bukkitSpawner.isOminous()) {
            return;
        }
        Block block = state.getBlock();
        String cacheKey = block.getWorld().getName() + ":" + block.getX() + "," + block.getY() + "," + block.getZ();
        ServerLevel level;
        TrialSpawnerBlockEntity entity;
        try {
            level = ((org.bukkit.craftbukkit.CraftWorld) block.getWorld()).getHandle();
            if (!(level.getBlockEntity(new net.minecraft.core.BlockPos(block.getX(), block.getY(), block.getZ()))
                    instanceof TrialSpawnerBlockEntity spawnerEntity)) {
                return;
            }
            entity = spawnerEntity;
        } catch (Throwable ignored) {
            return;
        }
        TrialSpawner spawner = entity.getTrialSpawner();
        TrialSpawnerState current = spawner.getState();
        TrialSpawnerState previous = this.lastState.put(cacheKey, current);
        if (current != TrialSpawnerState.EJECTING_REWARD || previous == TrialSpawnerState.EJECTING_REWARD) {
            return;   // 只在"刚进入 EJECTING_REWARD"这一次做，避免轮询重复触发
        }
        int multiplier = multiplier(omenLevel(spawner));
        if (multiplier <= 1) {
            return;
        }
        int players = spawner.getStateData().detectedPlayers.size();
        int extra = Math.max(1, players) * (multiplier - 1);
        try {
            var lootTable = spawner.ominousConfig().itemsToDropWhenOminous();
            for (int i = 0; i < extra; i++) {
                spawner.ejectReward(level, new net.minecraft.core.BlockPos(block.getX(), block.getY(), block.getZ()), lootTable);
            }
            this.plugin.getLogger().info("[vaultfix] " + cacheKey + " 不祥刷怪笼额外奖励 " + extra
                    + " 份（等级 " + omenLevel(spawner) + " × 倍率 " + multiplier + "，参与玩家 " + players + "）");
        } catch (Throwable throwable) {
            this.plugin.getLogger().warning("[vaultfix] 刷怪笼额外奖励失败：" + throwable);
        }
    }

    /** 找出"让它变成不祥的那个人"（带 Trial Omen 的参与者）喝的瓶子等级；找不到返回 0。 */
    private int omenLevel(TrialSpawner spawner) {
        for (UUID uuid : spawner.getStateData().detectedPlayers) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) {
                continue;
            }
            if (player.getPotionEffect(PotionEffectType.TRIAL_OMEN) == null) {
                continue;
            }
            return this.bottleLevel.getOrDefault(uuid, 0);
        }
        return 0;
    }

    private int multiplier(int level) {
        if (level <= 0 || this.byLevel.length == 0) {
            return 1;
        }
        int index = Math.min(level, this.byLevel.length - 1);
        return Math.max(1, this.byLevel[index]);
    }
}
