package top.miragedge.fixrepairingenchant;

import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;

public class FE_FixRepairingEnchant extends JavaPlugin {

    private Enchantment repairingEnchant = null;
    private long repairInterval; // 修复间隔（ticks）

    // 缓存配置值，避免每 tick 重复读取
    private boolean requireSneaking;
    private boolean checkInventory;
    private boolean showRepairMessage;
    private String repairMessageTemplate;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        reloadConfigValues();

        // 获取修复间隔（秒转换为ticks）
        repairInterval = getConfig().getLong("repair-interval", 5) * 20L;

        repairingEnchant = Enchantment.getByKey(NamespacedKey.minecraft("repairing"));
        if (repairingEnchant == null) {
            getLogger().warning("未找到 minecraft:repairing 附魔");
        } else {
            getLogger().info("已找到 repairing 附魔");
        }

        // 启动全局修复任务
        startGlobalRepairTask();

        getLogger().info("Aiyatsbus-fix-自生附魔，插件已启用，修复间隔：" + getConfig().getLong("repair-interval", 6) + "秒");
    }

    /**
     * 从 config.yml 缓存所有配置值。
     */
    private void reloadConfigValues() {
        requireSneaking = getConfig().getBoolean("require-sneaking", false);
        checkInventory = getConfig().getBoolean("check-inventory", true);
        showRepairMessage = getConfig().getBoolean("show-repair-message", false);
        repairMessageTemplate = getConfig().getString("repair-message",
                "&a自生附魔修复了 &e{item}&a，消耗 &e{xp}&a 点经验值");
    }

    @Override
    public void onDisable() {
        getLogger().info("Aiyatsbus-fix-自生附魔，插件已禁用");
    }

    private void startGlobalRepairTask() {
        // 按照配置的间隔执行修复任务
        new BukkitRunnable() {
            @Override
            public void run() {
                for (Player player : Bukkit.getOnlinePlayers()) {
                    if (player == null || !player.isOnline()) continue;

                    // 检查是否需要潜行
                    if (requireSneaking && !player.isSneaking()) {
                        continue;
                    }

                    // 处理玩家修复
                    processPlayerRepairs(player);
                }
            }
        }.runTaskTimer(this, repairInterval, repairInterval);
    }

    private void processPlayerRepairs(Player player) {
        if (repairingEnchant == null) return;

        // 获取玩家当前手持物品
        ItemStack mainHandItem = player.getInventory().getItemInMainHand();
        ItemStack offHandItem = player.getInventory().getItemInOffHand();

        // 处理装备栏（跳过手持物品）
        checkAndRepairItem(player, player.getInventory().getHelmet(), mainHandItem, offHandItem);
        checkAndRepairItem(player, player.getInventory().getChestplate(), mainHandItem, offHandItem);
        checkAndRepairItem(player, player.getInventory().getLeggings(), mainHandItem, offHandItem);
        checkAndRepairItem(player, player.getInventory().getBoots(), mainHandItem, offHandItem);

        // 处理背包物品（如果启用）
        if (checkInventory) {
            for (ItemStack item : player.getInventory().getStorageContents()) {
                if (item == null || item.getType().isAir()) continue;
                checkAndRepairItem(player, item, mainHandItem, offHandItem);
            }
        }
    }

    private void checkAndRepairItem(Player player, ItemStack item, ItemStack mainHandItem, ItemStack offHandItem) {
        // 检查是否是手持物品
        if (isItemInHand(item, mainHandItem, offHandItem)) {
            return; // 手持物品不处理
        }

        // 检查是否有repairing附魔
        int enchantLevel = item.getEnchantmentLevel(repairingEnchant);
        if (enchantLevel <= 0) return;

        // 获取该等级的配置
        RepairConfig config = getRepairConfig(enchantLevel);

        // 尝试修复物品
        tryRepairItem(player, item, config);
    }

    private boolean isItemInHand(ItemStack item, ItemStack mainHandItem, ItemStack offHandItem) {
        // 使用引用比较（传入的 item 直接来自 inventory 方法，同一对象）
        // 避免 ItemStack.equals() 因物品数量不一致导致的误判
        return (mainHandItem != null && mainHandItem == item)
            || (offHandItem != null && offHandItem == item);
    }

    private void tryRepairItem(Player player, ItemStack item, RepairConfig config) {
        // 检查是否为可修复物品
        if (!(item.getItemMeta() instanceof Damageable damageable)) {
            return;
        }

        int currentDamage = damageable.getDamage();

        // 如果已经满耐久，跳过
        if (currentDamage <= 0) {
            return;
        }

        // 检查玩家是否有足够经验
        int playerExp = getTotalExperience(player);
        if (playerExp < config.xpCost) {
            return;
        }

        // 计算修复量
        int repairAmount = Math.min(config.durability, currentDamage);

        // 扣除经验值
        deductExperience(player, config.xpCost);

        // 修复物品
        damageable.setDamage(currentDamage - repairAmount);
        item.setItemMeta((ItemMeta) damageable);

        // 显示消息
        if (showRepairMessage) {
            String message = repairMessageTemplate
                    .replace("{item}", getItemName(item))
                    .replace("{xp}", String.valueOf(config.xpCost))
                    .replace("{level}", String.valueOf(config.enchantLevel))
                    .replace("{repaired}", String.valueOf(repairAmount));
            player.sendMessage(message.replace('&', '§'));
        }
    }

    private RepairConfig getRepairConfig(int enchantLevel) {
        RepairConfig config = new RepairConfig();
        config.enchantLevel = enchantLevel;

        String levelKey = "levels." + enchantLevel;

        // 使用配置中的值，如果没有则使用默认值
        config.xpCost = getConfig().getInt(levelKey + ".xp-cost", enchantLevel * 2);
        config.durability = getConfig().getInt(levelKey + ".durability", enchantLevel);

        return config;
    }

    private int getTotalExperience(Player player) {
        int level = player.getLevel();
        float progress = player.getExp();

        // 计算总经验值
        int total = 0;

        // 累加之前等级的经验
        for (int i = 0; i < level; i++) {
            total += getExpForLevel(i);
        }

        // 加上当前等级的经验
        total += (int) (progress * getExpForLevel(level));

        return total;
    }

    private void deductExperience(Player player, int amount) {
        int currentTotal = getTotalExperience(player);
        int newTotal = currentTotal - amount;

        if (newTotal < 0) newTotal = 0;

        // 设置新的经验值
        setTotalExperience(player, newTotal);
    }

    private int getExpForLevel(int level) {
        if (level <= 15) {
            return 2 * level + 7;
        } else if (level <= 30) {
            return 5 * level - 38;
        } else {
            return 9 * level - 158;
        }
    }

    private void setTotalExperience(Player player, int totalExp) {
        int level = 0;
        int exp = totalExp;

        // 计算等级
        while (exp >= getExpForLevel(level)) {
            exp -= getExpForLevel(level);
            level++;
        }

        // 计算经验进度
        float progress = 0.0f;
        if (level > 0) {
            progress = (float) exp / getExpForLevel(level);
        }

        player.setLevel(level);
        player.setExp(progress);
    }

    private String getItemName(ItemStack item) {
        if (item.hasItemMeta() && item.getItemMeta().hasDisplayName()) {
            return item.getItemMeta().getDisplayName();
        }
        return item.getType().name().toLowerCase().replace("_", " ");
    }

    private static class RepairConfig {
        int enchantLevel;
        int xpCost;    // 消耗经验值
        int durability; // 修复耐久值
    }
}