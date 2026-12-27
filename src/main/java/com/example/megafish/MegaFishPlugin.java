package com.example.megafish;

import com.destroystokyo.paper.profile.ProfileProperty;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import java.io.File;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.event.entity.VillagerCareerChangeEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.FurnaceSmeltEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MainHand;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

/**
 * MegaFishPlugin v1.0.0 - Paper 26.3 (Java 25)
 *
 * v5 통합 마스터 기획서 2단계 구현체:
 * 1. 외부 플러그인 없는 기본 어부 주민 + TextDisplay 홀로그램 기반 "낚시꾼 NPC"
 * 2. 1cm ~ 10.00m(1,000cm) 5단계 길이 등급 & 전설 2.5배 보너스 & 전체 서버 방송
 * 3. 매일 06:00(침대 수면 스킵 포함) 오늘의 인기 어종(+30% 매입)
 * 4. 서버 최대어 TOP 10 기록판 + 개인 낚시 통계(data.yml 영속 저장)
 * 5. 바닐라 인챈트 금지 연동: 낚시 보물 인챈트 책 -> CustomForge 각인 뽑기권 자동 전환
 * 6. 낚은 대물 장비 정화 및 3단계 CustomForge 낚싯대 강화/각인 능력치 자동 연동
 */
public final class MegaFishPlugin extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {

    private static final long TICKS_PER_DAY = 24_000L;
    private static final long CLOCK_CHECK_INTERVAL_TICKS = 20L;
    private static final long AUTOSAVE_INTERVAL_TICKS = 1_200L;
    private static final int MAX_TOP_RECORDS = 10;

    // MegaFish 전용 PersistentDataContainer 키
    private NamespacedKey npcTagKey;
    private NamespacedKey npcLabelOwnerKey;
    private NamespacedKey fishSpeciesKey;
    private NamespacedKey fishLengthKey;
    private NamespacedKey fishGradeKey;
    private NamespacedKey fishCatcherKey;

    // 3단계 CustomForge 플러그인과 공유하는 연동 키 (독립 설치 가능)
    private NamespacedKey forgeTicketKey;
    private NamespacedKey forgeRodBigBonusKey;
    private NamespacedKey forgeRodRareBonusKey;
    private NamespacedKey forgeRodLegendaryMultKey;
    private NamespacedKey forgeRodTwinChanceKey;

    // 전역 설정
    private String targetWorldName = "world";
    private boolean requireVault = true;
    private boolean useVaultFormat = false;
    private String currencyUnit = "원";
    private long internalStartingBalance = 5_000L;

    private boolean allowUserCommand = false;
    private String npcDisplayName = "낚시꾼";
    private String npcSubtitle = "우클릭으로 수산시장 열기";
    private String npcSkinName = "";
    private String npcSkinTexture = "";
    private String npcSkinSignature = "";

    private double baseLengthCm = 50.0;
    private double lengthExponent = 1.15;
    private double legendaryBonus = 2.5;
    private double popularBonus = 1.30;
    private boolean popularBroadcast = true;
    private boolean convertBookToTicket = true;
    private boolean stripVanillaEnchantGear = true;
    private boolean protectCaughtFish = true;

    // 런타임 상태
    private boolean usingVault = false;
    private boolean initialized = false;
    private boolean dataDirty = false;

    private final Map<String, FishSpecies> speciesMap = new LinkedHashMap<>();
    private final List<FishSpecies> speciesOrder = new ArrayList<>();
    private final Map<FishGrade, GradeRule> gradeRules = new EnumMap<>(FishGrade.class);
    private final Map<Material, FishSpecies> materialToSpecies = new EnumMap<>(Material.class);

    private final Map<UUID, Long> internalBalances = new HashMap<>();
    private final Map<UUID, PlayerStats> playerStatsMap = new HashMap<>();
    private final List<FishRecord> topRecords = new ArrayList<>();

    private long lastProcessedDay = -1L;
    private String popularSpeciesKey = "cod";

    private File dataFile;
    private FileConfiguration dataConfig;
    private BukkitTask clockTask;
    private BukkitTask saveTask;

    // =========================================================================
    // 플러그인 생명주기
    // =========================================================================

    @Override
    public void onEnable() {
        npcTagKey = new NamespacedKey(this, "fish_npc");
        npcLabelOwnerKey = new NamespacedKey(this, "fish_npc_label_owner");
        fishSpeciesKey = new NamespacedKey(this, "fish_species");
        fishLengthKey = new NamespacedKey(this, "fish_length_cm");
        fishGradeKey = new NamespacedKey(this, "fish_grade");
        fishCatcherKey = new NamespacedKey(this, "fish_catcher");

        forgeTicketKey = sharedKey("customforge", "gacha_ticket");
        forgeRodBigBonusKey = sharedKey("customforge", "rod_big_bonus");
        forgeRodRareBonusKey = sharedKey("customforge", "rod_rare_bonus");
        forgeRodLegendaryMultKey = sharedKey("customforge", "rod_legendary_mult");
        forgeRodTwinChanceKey = sharedKey("customforge", "rod_twin_chance");

        saveDefaultConfig();
        loadSettings();
        loadSpeciesAndGrades();

        usingVault = setupEconomy();
        if (!usingVault && requireVault) {
            getLogger().severe("============================================================");
            getLogger().severe("Vault(또는 VaultUnlocked)와 경제 플러그인(EssentialsX)을 찾지 못했습니다!");
            getLogger().severe("자체 화폐로 임시 테스트하려면 config.yml의 economy.require-vault: false로 변경하세요.");
            getLogger().severe("============================================================");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        if (!usingVault) {
            getLogger().warning("Vault 미연동 상태입니다. 자체 화폐(data.yml) 모드로 동작합니다.");
        }

        loadDataFile();
        syncInitialDay();

        getServer().getPluginManager().registerEvents(this, this);
        bindCommand("fish");
        bindCommand("fishtop");
        bindCommand("fishnpc");
        bindCommand("fishadmin");

        clockTask = Bukkit.getScheduler().runTaskTimer(
                this,
                this::checkMinecraftClockEvents,
                CLOCK_CHECK_INTERVAL_TICKS,
                CLOCK_CHECK_INTERVAL_TICKS
        );
        saveTask = Bukkit.getScheduler().runTaskTimer(
                this,
                this::saveIfDirty,
                AUTOSAVE_INTERVAL_TICKS,
                AUTOSAVE_INTERVAL_TICKS
        );

        initialized = true;
        FishSpecies popular = getPopularSpecies();
        String ecoLabel = usingVault ? ("Vault → " + VaultEconomyBridge.getProviderName()) : "자체 화폐(data.yml)";
        getLogger().info("MegaFish v1.0.0 활성화 완료! 경제: " + ecoLabel
                + " | 어종: " + speciesOrder.size() + "종"
                + " | 오늘의 인기 어종: " + (popular != null ? popular.displayName : "없음"));
    }

    @Override
    public void onDisable() {
        if (clockTask != null) {
            clockTask.cancel();
            clockTask = null;
        }
        if (saveTask != null) {
            saveTask.cancel();
            saveTask = null;
        }
        if (initialized) {
            saveDataNow();
            initialized = false;
        }
        if (usingVault) {
            VaultEconomyBridge.reset();
            usingVault = false;
        }
        getLogger().info("MegaFish가 안전하게 종료되었습니다.");
    }

    private NamespacedKey sharedKey(String namespace, String key) {
        NamespacedKey parsed = NamespacedKey.fromString(namespace + ":" + key);
        return (parsed != null) ? parsed : new NamespacedKey(this, namespace + "_" + key);
    }

    private void bindCommand(String name) {
        var cmd = getCommand(name);
        if (cmd == null) {
            getLogger().warning("plugin.yml에서 명령어 '" + name + "'을(를) 찾을 수 없습니다.");
            return;
        }
        cmd.setExecutor(this);
        cmd.setTabCompleter(this);
    }

    // =========================================================================
    // Vault / VaultUnlocked 경제 브리지
    // =========================================================================

    private boolean setupEconomy() {
        try {
            Class.forName("net.milkbowl.vault.economy.Economy", false, getClass().getClassLoader());
        } catch (ClassNotFoundException | NoClassDefFoundError e) {
            return false;
        }
        return VaultEconomyBridge.hook();
    }

    private String getEconomyName() {
        return usingVault ? VaultEconomyBridge.getProviderName() : "자체 화폐 (Vault 미연동)";
    }

    private double getBalance(OfflinePlayer player) {
        if (usingVault) {
            return VaultEconomyBridge.getBalance(player);
        }
        return internalBalances.computeIfAbsent(player.getUniqueId(), ignored -> {
            dataDirty = true;
            return internalStartingBalance;
        });
    }

    private EconomyResult deposit(OfflinePlayer player, double amount) {
        if (!Double.isFinite(amount) || amount < 0.0) {
            return new EconomyResult(false, "잘못된 입금 금액입니다.");
        }
        if (usingVault) {
            return VaultEconomyBridge.deposit(player, amount);
        }
        long gain = Math.round(amount);
        long current = Math.round(getBalance(player));
        long updated = (gain > 0L && current > Long.MAX_VALUE - gain) ? Long.MAX_VALUE : (current + gain);
        internalBalances.put(player.getUniqueId(), updated);
        dataDirty = true;
        return new EconomyResult(true, "");
    }

    private record EconomyResult(boolean success, String errorMessage) {
    }

    private static final class VaultEconomyBridge {
        private static net.milkbowl.vault.economy.Economy economy;

        private VaultEconomyBridge() {
        }

        static boolean hook() {
            RegisteredServiceProvider<net.milkbowl.vault.economy.Economy> rsp =
                    Bukkit.getServicesManager().getRegistration(net.milkbowl.vault.economy.Economy.class);
            if (rsp == null) {
                economy = null;
                return false;
            }
            economy = rsp.getProvider();
            return economy != null;
        }

        static void reset() {
            economy = null;
        }

        static String getProviderName() {
            return (economy != null && economy.getName() != null) ? economy.getName() : "Vault Economy";
        }

        static double getBalance(OfflinePlayer player) {
            return Math.max(0.0, economy.getBalance(player));
        }

        static String format(double amount) {
            return economy.format(amount);
        }

        static EconomyResult deposit(OfflinePlayer player, double amount) {
            net.milkbowl.vault.economy.EconomyResponse res = economy.depositPlayer(player, amount);
            String msg = (res.errorMessage != null && !res.errorMessage.isBlank()) ? res.errorMessage : "입금 실패";
            return new EconomyResult(res.transactionSuccess(), msg);
        }
    }

    // =========================================================================
    // 설정 및 영속 데이터 로드 / 저장
    // =========================================================================

    private void loadSettings() {
        FileConfiguration cfg = getConfig();
        targetWorldName = cfg.getString("world-name", "world");
        requireVault = cfg.getBoolean("economy.require-vault", true);
        useVaultFormat = cfg.getBoolean("currency.use-vault-format", false);
        currencyUnit = cfg.getString("currency.unit", "원");
        internalStartingBalance = Math.max(0L, cfg.getLong("currency.internal-starting-balance", 5_000L));

        allowUserCommand = cfg.getBoolean("npc.allow-user-command", false);
        npcDisplayName = cfg.getString("npc.display-name", "낚시꾼");
        npcSubtitle = cfg.getString("npc.subtitle", "우클릭으로 수산시장 열기");
        npcSkinName = cfg.getString("npc.skin-name", "");
        npcSkinTexture = cfg.getString("npc.skin-texture", "");
        npcSkinSignature = cfg.getString("npc.skin-signature", "");

        baseLengthCm = Math.max(1.0, cfg.getDouble("fishing.base-length-cm", 50.0));
        lengthExponent = clamp(cfg.getDouble("fishing.length-exponent", 1.15), 0.5, 2.5);
        legendaryBonus = clamp(cfg.getDouble("fishing.legendary-bonus", 2.5), 1.0, 10.0);
        popularBonus = clamp(cfg.getDouble("fishing.popular-bonus", 1.30), 1.0, 3.0);
        popularBroadcast = cfg.getBoolean("fishing.popular-broadcast", true);
        convertBookToTicket = cfg.getBoolean("fishing.convert-enchanted-book-to-ticket", true);
        stripVanillaEnchantGear = cfg.getBoolean("fishing.strip-vanilla-enchant-gear", true);
        protectCaughtFish = cfg.getBoolean("fishing.protect-caught-fish", true);
    }

    private void loadSpeciesAndGrades() {
        speciesMap.clear();
        speciesOrder.clear();
        materialToSpecies.clear();

        ConfigurationSection spSec = getConfig().getConfigurationSection("species");
        if (spSec != null) {
            for (String key : spSec.getKeys(false)) {
                ConfigurationSection sec = spSec.getConfigurationSection(key);
                if (sec == null) continue;
                Material mat = Material.matchMaterial(sec.getString("material", ""));
                if (mat == null || !mat.isItem() || mat.isAir()) {
                    getLogger().warning("유효하지 않은 어종 아이템으로 건너뜁니다: " + key);
                    continue;
                }
                String name = sec.getString("name", key);
                long basePrice = Math.max(1L, sec.getLong("base-price", 32L));
                FishSpecies species = new FishSpecies(key, mat, name, basePrice);
                speciesMap.put(key, species);
                speciesOrder.add(species);
                materialToSpecies.put(mat, species);
            }
        }

        // 설정이 비어 있을 경우 안전 기본값 보충
        if (speciesOrder.isEmpty()) {
            addDefaultSpecies("cod", Material.COD, "대구", 32L);
            addDefaultSpecies("salmon", Material.SALMON, "연어", 48L);
            addDefaultSpecies("pufferfish", Material.PUFFERFISH, "복어", 80L);
            addDefaultSpecies("tropical_fish", Material.TROPICAL_FISH, "열대어", 120L);
        }

        gradeRules.clear();
        setDefaultGrade(FishGrade.NORMAL, "일반", 1, 59, 0.55, NamedTextColor.GRAY);
        setDefaultGrade(FishGrade.LARGE, "대어", 60, 149, 0.27, NamedTextColor.GREEN);
        setDefaultGrade(FishGrade.GIANT, "거대", 150, 299, 0.12, NamedTextColor.AQUA);
        setDefaultGrade(FishGrade.RARE, "희귀", 300, 599, 0.05, NamedTextColor.LIGHT_PURPLE);
        setDefaultGrade(FishGrade.LEGENDARY, "전설", 600, 1000, 0.01, NamedTextColor.GOLD);

        ConfigurationSection gSec = getConfig().getConfigurationSection("grades");
        if (gSec != null) {
            for (FishGrade grade : FishGrade.values()) {
                ConfigurationSection sec = gSec.getConfigurationSection(grade.name());
                if (sec == null) continue;
                GradeRule def = gradeRules.get(grade);
                String name = sec.getString("name", def.label);
                int minCm = Math.max(1, sec.getInt("min-cm", def.minCm));
                int maxCm = Math.max(minCm, sec.getInt("max-cm", def.maxCm));
                double chance = clamp(sec.getDouble("chance", def.chance), 0.0, 1.0);
                NamedTextColor color = resolveColor(sec.getString("color", ""), def.color);
                gradeRules.put(grade, new GradeRule(grade, name, minCm, maxCm, chance, color));
            }
        }
    }

    private void addDefaultSpecies(String key, Material mat, String name, long basePrice) {
        FishSpecies sp = new FishSpecies(key, mat, name, basePrice);
        speciesMap.put(key, sp);
        speciesOrder.add(sp);
        materialToSpecies.put(mat, sp);
    }

    private void setDefaultGrade(FishGrade grade, String label, int minCm, int maxCm, double chance, NamedTextColor color) {
        gradeRules.put(grade, new GradeRule(grade, label, minCm, maxCm, chance, color));
    }

    private NamedTextColor resolveColor(String raw, NamedTextColor fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        return switch (raw.toUpperCase(Locale.ROOT)) {
            case "WHITE" -> NamedTextColor.WHITE;
            case "GRAY" -> NamedTextColor.GRAY;
            case "GREEN" -> NamedTextColor.GREEN;
            case "AQUA" -> NamedTextColor.AQUA;
            case "BLUE" -> NamedTextColor.BLUE;
            case "LIGHT_PURPLE" -> NamedTextColor.LIGHT_PURPLE;
            case "YELLOW" -> NamedTextColor.YELLOW;
            case "GOLD" -> NamedTextColor.GOLD;
            case "RED" -> NamedTextColor.RED;
            default -> fallback;
        };
    }

    private void loadDataFile() {
        dataFile = new File(getDataFolder(), "data.yml");
        if (!dataFile.exists()) {
            try {
                File parent = dataFile.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    getLogger().warning("데이터 폴더 생성 실패: " + parent.getPath());
                }
                if (!dataFile.createNewFile()) {
                    getLogger().warning("data.yml 생성을 건너뛰었습니다.");
                }
            } catch (IOException e) {
                getLogger().log(Level.SEVERE, "data.yml 생성 중 오류 발생", e);
            }
        }

        dataConfig = YamlConfiguration.loadConfiguration(dataFile);
        lastProcessedDay = dataConfig.getLong("market.last-day", -1L);
        popularSpeciesKey = dataConfig.getString("market.popular-species", speciesOrder.getFirst().key);
        if (!speciesMap.containsKey(popularSpeciesKey)) {
            popularSpeciesKey = speciesOrder.getFirst().key;
        }

        internalBalances.clear();
        if (!usingVault) {
            ConfigurationSection balSec = dataConfig.getConfigurationSection("balances");
            if (balSec != null) {
                for (String key : balSec.getKeys(false)) {
                    try {
                        internalBalances.put(UUID.fromString(key), Math.max(0L, balSec.getLong(key, 0L)));
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            }
        }

        playerStatsMap.clear();
        ConfigurationSection stSec = dataConfig.getConfigurationSection("stats");
        if (stSec != null) {
            for (String key : stSec.getKeys(false)) {
                try {
                    UUID uuid = UUID.fromString(key);
                    PlayerStats st = new PlayerStats(
                            Math.max(0L, stSec.getLong(key + ".caught", 0L)),
                            Math.max(0L, stSec.getLong(key + ".sold-count", 0L)),
                            Math.max(0L, stSec.getLong(key + ".earned", 0L)),
                            Math.max(0, stSec.getInt(key + ".best-cm", 0)),
                            stSec.getString(key + ".best-species", ""),
                            Math.max(0L, stSec.getLong(key + ".tickets", 0L))
                    );
                    playerStatsMap.put(uuid, st);
                } catch (IllegalArgumentException ignored) {
                }
            }
        }

        topRecords.clear();
        ConfigurationSection topSec = dataConfig.getConfigurationSection("top-records");
        if (topSec != null) {
            for (String idx : topSec.getKeys(false)) {
                String playerName = topSec.getString(idx + ".player-name", "알 수 없음");
                String uuidStr = topSec.getString(idx + ".player-uuid", "");
                String spKey = topSec.getString(idx + ".species", "cod");
                int lengthCm = Math.max(1, topSec.getInt(idx + ".length-cm", 1));
                FishGrade grade = FishGrade.fromName(topSec.getString(idx + ".grade", "NORMAL"));
                long baseValue = Math.max(1L, topSec.getLong(idx + ".value", 1L));
                long caughtAt = Math.max(0L, topSec.getLong(idx + ".caught-at", 0L));
                topRecords.add(new FishRecord(uuidStr, playerName, spKey, lengthCm, grade, baseValue, caughtAt));
            }
            sortAndTrimRecords();
        }
    }

    private void saveIfDirty() {
        if (dataDirty) {
            saveDataNow();
        }
    }

    private void saveDataNow() {
        if (dataConfig == null || dataFile == null) return;

        dataConfig.set("market.last-day", lastProcessedDay);
        dataConfig.set("market.popular-species", popularSpeciesKey);

        if (!usingVault) {
            dataConfig.set("balances", null);
            for (Map.Entry<UUID, Long> e : internalBalances.entrySet()) {
                dataConfig.set("balances." + e.getKey(), e.getValue());
            }
        }

        dataConfig.set("stats", null);
        for (Map.Entry<UUID, PlayerStats> e : playerStatsMap.entrySet()) {
            String path = "stats." + e.getKey();
            PlayerStats st = e.getValue();
            dataConfig.set(path + ".caught", st.caughtCount);
            dataConfig.set(path + ".sold-count", st.soldCount);
            dataConfig.set(path + ".earned", st.totalEarned);
            dataConfig.set(path + ".best-cm", st.bestLengthCm);
            dataConfig.set(path + ".best-species", st.bestSpeciesKey);
            dataConfig.set(path + ".tickets", st.ticketsFound);
        }

        dataConfig.set("top-records", null);
        for (int i = 0; i < topRecords.size(); i++) {
            FishRecord r = topRecords.get(i);
            String path = "top-records." + (i + 1);
            dataConfig.set(path + ".player-uuid", r.playerUuid);
            dataConfig.set(path + ".player-name", r.playerName);
            dataConfig.set(path + ".species", r.speciesKey);
            dataConfig.set(path + ".length-cm", r.lengthCm);
            dataConfig.set(path + ".grade", r.grade.name());
            dataConfig.set(path + ".value", r.baseValue);
            dataConfig.set(path + ".caught-at", r.caughtAtMillis);
        }

        try {
            dataConfig.save(dataFile);
            dataDirty = false;
        } catch (IOException e) {
            getLogger().log(Level.SEVERE, "data.yml 저장 중 오류 발생", e);
        }
    }

    // =========================================================================
    // 마인크래프트 시간 감지 (매일 06:00 오늘의 인기 어종 갱신)
    // =========================================================================

    private World getReferenceWorld() {
        World world = Bukkit.getWorld(targetWorldName);
        if (world != null) return world;
        for (World w : Bukkit.getWorlds()) {
            if (w.getEnvironment() == World.Environment.NORMAL) return w;
        }
        return Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().getFirst();
    }

    private void syncInitialDay() {
        World world = getReferenceWorld();
        if (world == null) return;
        long currentDay = Math.floorDiv(world.getFullTime(), TICKS_PER_DAY);
        if (lastProcessedDay < 0L) {
            lastProcessedDay = currentDay;
            rotatePopularSpecies(false);
            saveDataNow();
        }
    }

    private void checkMinecraftClockEvents() {
        World world = getReferenceWorld();
        if (world == null) return;

        long currentDay = Math.floorDiv(world.getFullTime(), TICKS_PER_DAY);
        if (lastProcessedDay < 0L) {
            lastProcessedDay = currentDay;
            dataDirty = true;
            return;
        }
        if (currentDay > lastProcessedDay) {
            lastProcessedDay = currentDay;
            rotatePopularSpecies(popularBroadcast);
        } else if (currentDay < lastProcessedDay) {
            lastProcessedDay = currentDay;
            dataDirty = true;
        }
    }

    private void rotatePopularSpecies(boolean announce) {
        if (speciesOrder.isEmpty()) return;
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        List<FishSpecies> candidates = speciesOrder.stream()
                .filter(s -> speciesOrder.size() == 1 || !s.key.equals(popularSpeciesKey))
                .toList();
        FishSpecies next = candidates.get(rng.nextInt(candidates.size()));
        popularSpeciesKey = next.key;
        dataDirty = true;
        saveDataNow();

        // 열려 있는 낚시 GUI 실시간 반영
        for (Player online : Bukkit.getOnlinePlayers()) {
            InventoryHolder topHolder = online.getOpenInventory().getTopInventory().getHolder();
            if (topHolder instanceof FishGuiHolder holder) {
                renderGui(holder, online);
            }
        }

        if (announce) {
            int bonusPct = (int) Math.round((popularBonus - 1.0) * 100.0);
            Component msg = Component.text("[수산시장] ", NamedTextColor.AQUA, TextDecoration.BOLD)
                    .append(Component.text("오늘의 인기 어종은 ", NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false))
                    .append(Component.text(next.displayName, NamedTextColor.GOLD, TextDecoration.BOLD))
                    .append(Component.text(" 입니다! (판매가 +" + bonusPct + "% 보너스)", NamedTextColor.GREEN)
                            .decoration(TextDecoration.BOLD, false));
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.sendMessage(msg);
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.55f, 1.3f);
            }
        }
    }

    private FishSpecies getPopularSpecies() {
        return speciesMap.getOrDefault(popularSpeciesKey, speciesOrder.getFirst());
    }

    // =========================================================================
    // 핵심 낚시 로직 (1cm ~ 10m 길이 추첨 / 보상 전환 / TOP 10 / 방송)
    // =========================================================================

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerFish(PlayerFishEvent event) {
        if (event.getState() != PlayerFishEvent.State.CAUGHT_FISH) return;
        if (!(event.getCaught() instanceof Item caughtItem)) return;

        Player player = event.getPlayer();
        ItemStack original = caughtItem.getItemStack();
        Material type = original.getType();

        // 1) 바닐라 인챈트 책 -> CustomForge 각인 뽑기권 자동 전환
        if (convertBookToTicket && type == Material.ENCHANTED_BOOK) {
            ItemStack ticket = createForgeTicket(1);
            caughtItem.setItemStack(ticket);

            PlayerStats stats = getStats(player.getUniqueId());
            stats.ticketsFound += 1L;
            dataDirty = true;

            player.sendMessage(Component.text("[대물 낚시] ", NamedTextColor.AQUA, TextDecoration.BOLD)
                    .append(Component.text("인챈트 책 대신 ", NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false))
                    .append(Component.text("대장간 각인 뽑기권 1장", NamedTextColor.GOLD, TextDecoration.BOLD))
                    .append(Component.text("을 건져 올렸습니다!", NamedTextColor.GREEN).decoration(TextDecoration.BOLD, false)));
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.35f);
            return;
        }

        // 2) 바닐라 인챈트가 붙은 일반 장비(활·낚싯대 등) 정화
        if (stripVanillaEnchantGear && !materialToSpecies.containsKey(type) && !original.getEnchantments().isEmpty()) {
            ItemStack cleaned = original.clone();
            for (Enchantment ench : new ArrayList<>(cleaned.getEnchantments().keySet())) {
                cleaned.removeEnchantment(ench);
            }
            caughtItem.setItemStack(cleaned);
            player.sendMessage(Component.text("[안내] ", NamedTextColor.YELLOW)
                    .append(Component.text("건져 올린 장비의 바닐라 인챈트가 정화되었습니다. (대장장이 NPC에서 강화하세요!)", NamedTextColor.GRAY)));
            return;
        }

        // 3) 4종 물고기 -> 1cm ~ 10.00m MegaFish 변환
        FishSpecies species = materialToSpecies.get(type);
        if (species == null) return;

        ItemStack rod = resolveFishingRod(player, event.getHand());
        double bigBonus = getRodDouble(rod, forgeRodBigBonusKey, 0.0);
        double rareBonus = getRodDouble(rod, forgeRodRareBonusKey, 0.0);
        double legMult = Math.max(1.0, getRodDouble(rod, forgeRodLegendaryMultKey, 1.0));
        double twinChance = clamp(getRodDouble(rod, forgeRodTwinChanceKey, 0.0), 0.0, 0.50);

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        CaughtFishResult first = rollFish(species, bigBonus, rareBonus, legMult, rng);
        caughtItem.setItemStack(createMegaFishItem(first.species, first.grade, first.lengthCm, player.getName()));
        processCatchRewards(player, first);

        // CustomForge +10 낚싯대 쌍낚시 보너스 (기본 0%, +10 강화 시 15%)
        if (twinChance > 0.0 && rng.nextDouble() < twinChance) {
            CaughtFishResult bonus = rollFish(species, bigBonus, rareBonus, legMult, rng);
            ItemStack bonusStack = createMegaFishItem(bonus.species, bonus.grade, bonus.lengthCm, player.getName());
            Item dropped = caughtItem.getWorld().dropItem(caughtItem.getLocation(), bonusStack);
            dropped.setVelocity(caughtItem.getVelocity().clone().add(new Vector(
                    rng.nextDouble(-0.08, 0.08), 0.12, rng.nextDouble(-0.08, 0.08)
            )));
            processCatchRewards(player, bonus);
            player.sendMessage(Component.text("[쌍낚시!] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(Component.text("+10 낚싯대 효과로 물고기 1마리를 추가로 낚았습니다!", NamedTextColor.YELLOW)
                            .decoration(TextDecoration.BOLD, false)));
        }
    }

    private ItemStack resolveFishingRod(Player player, EquipmentSlot hand) {
        if (hand != null) {
            ItemStack held = player.getInventory().getItem(hand);
            if (held != null && held.getType() == Material.FISHING_ROD) {
                return held;
            }
        }
        ItemStack main = player.getInventory().getItemInMainHand();
        if (main.getType() == Material.FISHING_ROD) return main;
        ItemStack off = player.getInventory().getItemInOffHand();
        if (off.getType() == Material.FISHING_ROD) return off;
        return null;
    }

    private double getRodDouble(ItemStack rod, NamespacedKey key, double fallback) {
        if (rod == null || !rod.hasItemMeta()) return fallback;
        Double val = rod.getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.DOUBLE);
        return (val != null && Double.isFinite(val)) ? val : fallback;
    }

    private CaughtFishResult rollFish(FishSpecies species, double bigBonus, double rareBonus,
                                      double legMult, ThreadLocalRandom rng) {
        double legChance = clamp(gradeRules.get(FishGrade.LEGENDARY).chance * legMult, 0.0, 0.25);
        double rareChance = clamp(gradeRules.get(FishGrade.RARE).chance + rareBonus + bigBonus * 0.25, 0.0, 0.50);
        double giantChance = clamp(gradeRules.get(FishGrade.GIANT).chance + bigBonus * 0.35, 0.0, 0.60);
        double largeChance = clamp(gradeRules.get(FishGrade.LARGE).chance + bigBonus * 0.40, 0.0, 0.70);

        double roll = rng.nextDouble();
        FishGrade grade;
        if (roll < legChance) {
            grade = FishGrade.LEGENDARY;
        } else if (roll < legChance + rareChance) {
            grade = FishGrade.RARE;
        } else if (roll < legChance + rareChance + giantChance) {
            grade = FishGrade.GIANT;
        } else if (roll < legChance + rareChance + giantChance + largeChance) {
            grade = FishGrade.LARGE;
        } else {
            grade = FishGrade.NORMAL;
        }

        GradeRule rule = gradeRules.get(grade);
        int lengthCm = rng.nextInt(rule.minCm, rule.maxCm + 1);
        return new CaughtFishResult(species, grade, lengthCm);
    }

    private void processCatchRewards(Player player, CaughtFishResult result) {
        GradeRule rule = gradeRules.get(result.grade);
        long baseValue = calculateFishPrice(result.species, result.lengthCm, result.grade, false);
        long currentValue = calculateFishPrice(result.species, result.lengthCm, result.grade, true);
        String lengthText = formatLength(result.lengthCm);

        PlayerStats stats = getStats(player.getUniqueId());
        stats.caughtCount += 1L;
        if (result.lengthCm > stats.bestLengthCm) {
            stats.bestLengthCm = result.lengthCm;
            stats.bestSpeciesKey = result.species.key;
        }

        boolean wasNewServerFirst = false;
        int prevBest = topRecords.isEmpty() ? 0 : topRecords.getFirst().lengthCm;
        if (result.lengthCm > prevBest) {
            wasNewServerFirst = true;
        }

        // 서버 TOP 10 기록 반영
        topRecords.add(new FishRecord(
                player.getUniqueId().toString(),
                player.getName(),
                result.species.key,
                result.lengthCm,
                result.grade,
                baseValue,
                System.currentTimeMillis()
        ));
        sortAndTrimRecords();
        dataDirty = true;

        // 개인 알림
        Component personal = Component.text("[" + rule.label + "] ", rule.color, TextDecoration.BOLD)
                .append(plain(result.species.displayName + " " + lengthText, NamedTextColor.WHITE))
                .append(plain(" (판매가 " + formatMoney(currentValue) + ")", NamedTextColor.YELLOW));
        player.sendActionBar(personal);

        if (result.grade == FishGrade.RARE) {
            player.sendMessage(Component.text("[희귀 대어!] ", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                    .append(plain(result.species.displayName + " " + lengthText + " 를 낚았습니다! (예상 " + formatMoney(currentValue) + ")", NamedTextColor.WHITE)));
            player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.9f, 1.4f);
        } else if (result.grade == FishGrade.LEGENDARY) {
            // 전설 등급 전체 서버 방송 + 타이틀 + 사운드
            Title title = Title.title(
                    plainBold("전설 대어 출현!", NamedTextColor.GOLD),
                    plain(result.species.displayName + " · " + lengthText, NamedTextColor.YELLOW),
                    Title.Times.times(Duration.ofMillis(400), Duration.ofSeconds(3), Duration.ofMillis(700))
            );
            Bukkit.broadcast(Component.text("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━", NamedTextColor.GOLD));
            Bukkit.broadcast(Component.text("[전설 낚시] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(plain(player.getName() + "님이 ", NamedTextColor.WHITE))
                    .append(plainBold(result.species.displayName + " " + lengthText, NamedTextColor.YELLOW))
                    .append(plain("를 낚아 올렸습니다! (가치: " + formatMoney(currentValue) + ")", NamedTextColor.GREEN)));
            Bukkit.broadcast(Component.text("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━", NamedTextColor.GOLD));

            for (Player online : Bukkit.getOnlinePlayers()) {
                online.playSound(online.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.65f, 1.0f);
            }
            player.showTitle(title);
        } else if (wasNewServerFirst && result.lengthCm >= 100) {
            Bukkit.broadcast(Component.text("[신기록!] ", NamedTextColor.AQUA, TextDecoration.BOLD)
                    .append(plain(player.getName() + "님이 서버 최대어 기록을 경신했습니다! (", NamedTextColor.WHITE))
                    .append(plainBold(result.species.displayName + " " + lengthText, NamedTextColor.YELLOW))
                    .append(plain(")", NamedTextColor.WHITE)));
        }
    }

    private long calculateFishPrice(FishSpecies species, int lengthCm, FishGrade grade, boolean applyPopular) {
        double raw = species.basePrice * Math.pow(lengthCm / baseLengthCm, lengthExponent);
        if (grade == FishGrade.LEGENDARY) {
            raw *= legendaryBonus;
        }
        if (applyPopular && species.key.equals(popularSpeciesKey)) {
            raw *= popularBonus;
        }
        return Math.max(1L, Math.round(raw));
    }

    private ItemStack createMegaFishItem(FishSpecies species, FishGrade grade, int lengthCm, String catcherName) {
        GradeRule rule = gradeRules.get(grade);
        long baseValue = calculateFishPrice(species, lengthCm, grade, false);
        String lengthText = formatLength(lengthCm);

        ItemStack stack = new ItemStack(species.material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(plainBold("[" + rule.label + "] " + species.displayName + " ", rule.color)
                    .append(plain(lengthText, NamedTextColor.WHITE)));

            List<Component> lore = new ArrayList<>();
            lore.add(plain("길이: ", NamedTextColor.GRAY).append(plain(lengthText, NamedTextColor.YELLOW)));
            lore.add(plain("등급: ", NamedTextColor.GRAY).append(plainBold(rule.label, rule.color)));
            lore.add(plain("기본 판매가: ", NamedTextColor.GRAY).append(plain(formatMoney(baseValue), NamedTextColor.GREEN)));
            if (grade == FishGrade.LEGENDARY) {
                lore.add(plain("★ 전설 보너스 x" + formatMultiplier(legendaryBonus) + " 적용됨!", NamedTextColor.GOLD));
                meta.setEnchantmentGlintOverride(true);
            }
            lore.add(plain("낚은 사람: " + catcherName, NamedTextColor.DARK_GRAY));
            lore.add(Component.empty());
            lore.add(plain("마을의 낚시꾼 NPC에게 판매하세요!", NamedTextColor.AQUA));
            meta.lore(lore);

            PersistentDataContainer pdc = meta.getPersistentDataContainer();
            pdc.set(fishSpeciesKey, PersistentDataType.STRING, species.key);
            pdc.set(fishLengthKey, PersistentDataType.INTEGER, lengthCm);
            pdc.set(fishGradeKey, PersistentDataType.STRING, grade.name());
            pdc.set(fishCatcherKey, PersistentDataType.STRING, catcherName);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private ItemStack createForgeTicket(int amount) {
        ItemStack stack = new ItemStack(Material.PAPER, Math.max(1, amount));
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(plainBold("대장간 각인 뽑기권", NamedTextColor.GOLD));
            meta.lore(List.of(
                    plain("대장장이 NPC의 각인 뽑기를", NamedTextColor.GRAY),
                    plain("1회 무료로 사용할 수 있는 티켓입니다!", NamedTextColor.YELLOW),
                    Component.empty(),
                    plain("획득처: 낚시 보물 / 던전 탐험", NamedTextColor.DARK_GRAY)
            ));
            meta.setEnchantmentGlintOverride(true);
            meta.getPersistentDataContainer().set(forgeTicketKey, PersistentDataType.BYTE, (byte) 1);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private MegaFishData readMegaFish(ItemStack stack) {
        if (stack == null || stack.getType().isAir() || !stack.hasItemMeta()) return null;
        PersistentDataContainer pdc = stack.getItemMeta().getPersistentDataContainer();
        String spKey = pdc.get(fishSpeciesKey, PersistentDataType.STRING);
        Integer cm = pdc.get(fishLengthKey, PersistentDataType.INTEGER);
        if (spKey == null || cm == null || cm <= 0) return null;
        FishSpecies sp = speciesMap.get(spKey);
        if (sp == null) return null;
        FishGrade grade = FishGrade.fromName(pdc.get(fishGradeKey, PersistentDataType.STRING));
        return new MegaFishData(sp, cm, grade);
    }

    @EventHandler(ignoreCancelled = true)
    public void onConsumeMegaFish(PlayerItemConsumeEvent event) {
        if (!protectCaughtFish) return;
        if (readMegaFish(event.getItem()) != null) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(Component.text("[보호] ", NamedTextColor.YELLOW)
                    .append(Component.text("낚은 대물 물고기는 실수 방지를 위해 먹을 수 없습니다. 낚시꾼 NPC에게 판매하세요!", NamedTextColor.GRAY)));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onSmeltMegaFish(FurnaceSmeltEvent event) {
        if (!protectCaughtFish) return;
        if (readMegaFish(event.getSource()) != null) {
            event.setCancelled(true);
        }
    }

    private void sortAndTrimRecords() {
        topRecords.sort(Comparator.comparingInt((FishRecord r) -> r.lengthCm).reversed()
                .thenComparingLong(r -> r.caughtAtMillis));
        while (topRecords.size() > MAX_TOP_RECORDS) {
            topRecords.removeLast();
        }
    }

    private PlayerStats getStats(UUID uuid) {
        return playerStatsMap.computeIfAbsent(uuid, ignored -> new PlayerStats(0L, 0L, 0L, 0, "", 0L));
    }

    // =========================================================================
    // 낚시꾼 NPC 소환 · 제거 · 보호 이벤트
    // =========================================================================

    private ItemStack dyedLeather(Material mat, int r, int g, int b) {
        ItemStack stack = new ItemStack(mat);
        if (stack.getItemMeta() instanceof LeatherArmorMeta meta) {
            meta.setColor(Color.fromRGB(r, g, b));
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private ResolvableProfile buildNpcProfile() {
        if (npcSkinTexture != null && !npcSkinTexture.isBlank()) {
            ResolvableProfile.Builder b = ResolvableProfile.resolvableProfile();
            if (npcSkinName != null && !npcSkinName.isBlank()) b.name(npcSkinName);
            b.addProperty(new ProfileProperty("textures", npcSkinTexture,
                    (npcSkinSignature != null && !npcSkinSignature.isBlank()) ? npcSkinSignature : null));
            return b.build();
        }
        if (npcSkinName != null && !npcSkinName.isBlank()) {
            return ResolvableProfile.resolvableProfile().name(npcSkinName).build();
        }
        return null;
    }

    private void spawnFishNpc(Player player) {
        Location loc = player.getLocation();
        World world = loc.getWorld();
        if (world == null) {
            player.sendMessage(errorMsg("현재 월드 정보를 찾을 수 없습니다."));
            return;
        }

        world.spawn(loc, Mannequin.class, m -> {
            m.setImmovable(true);
            m.setInvulnerable(true);
            m.setSilent(true);
            m.setPersistent(true);
            m.setRemoveWhenFarAway(false);
            m.setMainHand(MainHand.RIGHT);
            m.customName(plainBold(npcDisplayName, NamedTextColor.AQUA));
            m.setCustomNameVisible(true);
            m.setDescription(plain(npcSubtitle, NamedTextColor.YELLOW));

            ResolvableProfile profile = buildNpcProfile();
            if (profile != null) m.setProfile(profile);

            EntityEquipment eq = m.getEquipment();
            if (eq != null) {
                eq.setHelmet(dyedLeather(Material.LEATHER_HELMET, 210, 180, 110));
                eq.setChestplate(dyedLeather(Material.LEATHER_CHESTPLATE, 38, 128, 158));
                eq.setLeggings(dyedLeather(Material.LEATHER_LEGGINGS, 45, 72, 112));
                eq.setBoots(dyedLeather(Material.LEATHER_BOOTS, 64, 52, 42));
                eq.setItemInMainHand(new ItemStack(Material.FISHING_ROD));
                eq.setItemInOffHand(new ItemStack(Material.TROPICAL_FISH_BUCKET));
            }
            m.getPersistentDataContainer().set(npcTagKey, PersistentDataType.BYTE, (byte) 1);
        });

        player.playSound(loc, Sound.ENTITY_FISHING_BOBBER_SPLASH, 0.8f, 1.15f);
        player.sendMessage(Component.text("[낚시 NPC] ", NamedTextColor.AQUA, TextDecoration.BOLD)
                .append(Component.text("마네킹 낚시꾼 NPC를 소환했습니다! (제거: 바라보고 /낚시npc 제거)", NamedTextColor.GREEN)
                        .decoration(TextDecoration.BOLD, false)));
    }

    private void removeLookedFishNpc(Player player) {
        Location eye = player.getEyeLocation();
        Vector direction = eye.getDirection().normalize();

        Entity bestTarget = null;
        double bestScore = -1.0;

        for (Entity entity : player.getNearbyEntities(6.0, 6.0, 6.0)) {
            if (!(entity instanceof Mannequin || entity instanceof Villager) || !isFishNpc(entity)) continue;
            Vector toEntity = entity.getLocation().add(0.0, 1.0, 0.0).toVector().subtract(eye.toVector());
            double distance = toEntity.length();
            if (distance > 6.5) continue;
            double dot = toEntity.normalize().dot(direction);
            if (dot > 0.78) {
                double score = dot - (distance * 0.03);
                if (score > bestScore) {
                    bestScore = score;
                    bestTarget = entity;
                }
            }
        }

        if (bestTarget == null) {
            player.sendMessage(errorMsg("6칸 이내에서 바라보는 낚시꾼 NPC를 찾지 못했습니다."));
            return;
        }

        removeNpcLabels(bestTarget);
        bestTarget.remove();
        player.playSound(player.getLocation(), Sound.ENTITY_ITEM_BREAK, 0.6f, 1.0f);
        player.sendMessage(Component.text("[낚시 NPC] ", NamedTextColor.AQUA)
                .append(Component.text("낚시꾼 NPC를 제거했습니다.", NamedTextColor.YELLOW)));
    }

    private void removeNpcLabels(Entity villager) {
        String ownerId = villager.getUniqueId().toString();
        for (Entity nearby : villager.getNearbyEntities(3.0, 5.0, 3.0)) {
            if (nearby instanceof TextDisplay display) {
                String tag = display.getPersistentDataContainer().get(npcLabelOwnerKey, PersistentDataType.STRING);
                if (ownerId.equals(tag)) {
                    display.remove();
                }
            }
        }
    }

    private boolean isFishNpc(Entity entity) {
        if (entity == null) return false;
        Byte marker = entity.getPersistentDataContainer().get(npcTagKey, PersistentDataType.BYTE);
        return marker != null && marker == (byte) 1;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerInteractEntity(PlayerInteractEntityEvent event) {
        if (!isFishNpc(event.getRightClicked())) return;
        event.setCancelled(true);
        if (event.getHand() != EquipmentSlot.HAND) return;
        Player player = event.getPlayer();
        openMainGui(player);
        player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_TRADE, 0.7f, 1.05f);
    }

    @EventHandler
    public void onNpcDamage(EntityDamageEvent event) {
        if (isFishNpc(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler
    public void onNpcCombust(EntityCombustEvent event) {
        if (isFishNpc(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler
    public void onNpcTransform(EntityTransformEvent event) {
        if (isFishNpc(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler
    public void onNpcCareerChange(VillagerCareerChangeEvent event) {
        if (isFishNpc(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler
    public void onNpcDeath(EntityDeathEvent event) {
        if (isFishNpc(event.getEntity())) removeNpcLabels(event.getEntity());
    }

    // =========================================================================
    // GUI 시스템 (메인 수산시장 / 최대어 TOP 10 / 시세·등급 도감)
    // =========================================================================

    private void openMainGui(Player player) {
        FishGuiHolder holder = new FishGuiHolder(GuiType.MAIN);
        Inventory inv = Bukkit.createInventory(holder, 45, plainBold("MegaFish 수산시장", NamedTextColor.DARK_AQUA));
        holder.setInventory(inv);
        renderGui(holder, player);
        player.openInventory(inv);
    }

    private void openTopGui(Player player) {
        FishGuiHolder holder = new FishGuiHolder(GuiType.TOP10);
        Inventory inv = Bukkit.createInventory(holder, 36, plainBold("서버 최대어 TOP 10", NamedTextColor.GOLD));
        holder.setInventory(inv);
        renderGui(holder, player);
        player.openInventory(inv);
    }

    private void openGuideGui(Player player) {
        FishGuiHolder holder = new FishGuiHolder(GuiType.GUIDE);
        Inventory inv = Bukkit.createInventory(holder, 27, plainBold("어종 시세 · 등급 확률표", NamedTextColor.DARK_AQUA));
        holder.setInventory(inv);
        renderGui(holder, player);
        player.openInventory(inv);
    }

    private void renderGui(FishGuiHolder holder, Player player) {
        switch (holder.type) {
            case MAIN -> renderMainGui(holder, player);
            case TOP10 -> renderTopGui(holder);
            case GUIDE -> renderGuideGui(holder);
        }
    }

    private void renderMainGui(FishGuiHolder holder, Player player) {
        Inventory inv = holder.getInventory();
        inv.clear();
        fillBackground(inv, Material.GRAY_STAINED_GLASS_PANE);
        inv.setItem(0, simpleIcon(Material.LIGHT_BLUE_STAINED_GLASS_PANE, Component.text(" "), List.of()));
        inv.setItem(8, simpleIcon(Material.LIGHT_BLUE_STAINED_GLASS_PANE, Component.text(" "), List.of()));
        inv.setItem(36, simpleIcon(Material.CYAN_STAINED_GLASS_PANE, Component.text(" "), List.of()));
        inv.setItem(44, simpleIcon(Material.CYAN_STAINED_GLASS_PANE, Component.text(" "), List.of()));

        // 슬롯 4: 오늘의 인기 어종
        FishSpecies popular = getPopularSpecies();
        int bonusPct = (int) Math.round((popularBonus - 1.0) * 100.0);
        World world = getReferenceWorld();
        String remain = (world != null) ? formatTimeUntilSix(world.getTime()) : "알 수 없음";
        inv.setItem(4, simpleIcon(
                popular.material,
                plainBold("★ 오늘의 인기 어종: " + popular.displayName, NamedTextColor.GOLD),
                List.of(
                        plain("매입 보너스: +" + bonusPct + "% (x" + formatMultiplier(popularBonus) + ")", NamedTextColor.GREEN),
                        plain("50cm 기준가: " + formatMoney(popular.basePrice) + " → " + formatMoney(Math.round(popular.basePrice * popularBonus)), NamedTextColor.YELLOW),
                        plain("10.00m 전설가: " + formatMoney(calculateFishPrice(popular, 1000, FishGrade.LEGENDARY, true)), NamedTextColor.GOLD),
                        Component.empty(),
                        plain("다음 06:00 교체까지: 약 " + remain, NamedTextColor.AQUA),
                        plain("(침대 수면 스킵 시 즉시 교체!)", NamedTextColor.DARK_GRAY)
                )
        ));

        // 슬롯 11: 일괄 판매 (일반~희귀 vs 전설 포함)
        SellSummary summary = inspectInventory(player);
        inv.setItem(11, simpleIcon(
                Material.CHEST,
                plainBold("물고기 일괄 판매", NamedTextColor.GREEN),
                List.of(
                        plain("일반~희귀: " + summary.normalCount + "마리 (" + formatMoney(summary.normalValue) + ")", NamedTextColor.WHITE),
                        plain("전설 등급: " + summary.legendaryCount + "마리 (" + formatMoney(summary.legendaryValue) + ")", NamedTextColor.GOLD),
                        Component.empty(),
                        plain("▶ 좌클릭: 일반~희귀만 안전 판매", NamedTextColor.YELLOW),
                        plain("▶ Shift + 좌클릭: 전설 포함 전부 판매!", NamedTextColor.RED),
                        plain("※ 일반 상점(StockShop) 물고기는 제외됩니다.", NamedTextColor.DARK_GRAY)
                )
        ));

        // 슬롯 13: 손에 든 물고기 개별 판매
        ItemStack hand = player.getInventory().getItemInMainHand();
        MegaFishData heldFish = readMegaFish(hand);
        if (heldFish != null) {
            long unitPrice = calculateFishPrice(heldFish.species, heldFish.lengthCm, heldFish.grade, true);
            long totalPrice = unitPrice * hand.getAmount();
            boolean isPop = heldFish.species.key.equals(popularSpeciesKey);
            GradeRule rule = gradeRules.get(heldFish.grade);
            inv.setItem(13, simpleIcon(
                    heldFish.species.material,
                    plainBold("손에 든 물고기 판매", NamedTextColor.AQUA),
                    List.of(
                            plain("[" + rule.label + "] " + heldFish.species.displayName + " " + formatLength(heldFish.lengthCm), rule.color),
                            plain("수량: " + hand.getAmount() + "마리", NamedTextColor.GRAY),
                            plain("매입 금액: " + formatMoney(totalPrice) + (isPop ? " (인기 +" + bonusPct + "%!)" : ""), NamedTextColor.GREEN),
                            Component.empty(),
                            plain("▶ 클릭하여 바로 판매", NamedTextColor.YELLOW)
                    )
            ));
        } else {
            inv.setItem(13, simpleIcon(
                    Material.FISHING_ROD,
                    plainBold("손에 든 물고기 판매", NamedTextColor.GRAY),
                    List.of(
                            plain("판매할 대물 물고기를 손에 든 채", NamedTextColor.GRAY),
                            plain("이 버튼을 눌러 1마리만 팔 수 있어요!", NamedTextColor.GRAY)
                    )
            ));
        }

        // 슬롯 15: 서버 최대어 TOP 10
        List<Component> topPreview = new ArrayList<>();
        if (topRecords.isEmpty()) {
            topPreview.add(plain("아직 기록된 대물이 없습니다.", NamedTextColor.GRAY));
        } else {
            for (int i = 0; i < Math.min(3, topRecords.size()); i++) {
                FishRecord r = topRecords.get(i);
                FishSpecies sp = speciesMap.get(r.speciesKey);
                String spName = (sp != null) ? sp.displayName : r.speciesKey;
                topPreview.add(plain("#" + (i + 1) + " " + r.playerName + " - " + spName + " " + formatLength(r.lengthCm),
                        i == 0 ? NamedTextColor.GOLD : NamedTextColor.WHITE));
            }
        }
        topPreview.add(Component.empty());
        topPreview.add(plain("▶ 클릭하여 전체 TOP 10 보기", NamedTextColor.YELLOW));
        inv.setItem(15, simpleIcon(Material.NETHER_STAR, plainBold("서버 최대어 TOP 10", NamedTextColor.GOLD), topPreview));

        // 슬롯 29: 내 낚시 기록
        PlayerStats st = getStats(player.getUniqueId());
        String bestText = "없음";
        if (st.bestLengthCm > 0) {
            FishSpecies bsp = speciesMap.get(st.bestSpeciesKey);
            bestText = (bsp != null ? bsp.displayName : st.bestSpeciesKey) + " " + formatLength(st.bestLengthCm);
        }
        inv.setItem(29, simpleIcon(
                Material.EMERALD,
                plainBold("내 낚시 기록", NamedTextColor.GREEN),
                List.of(
                        plain("총 낚은 횟수: " + formatNumber(st.caughtCount) + "마리", NamedTextColor.WHITE),
                        plain("누적 판매량: " + formatNumber(st.soldCount) + "마리", NamedTextColor.GRAY),
                        plain("누적 수익: " + formatMoney(st.totalEarned), NamedTextColor.GOLD),
                        plain("개인 최고어: " + bestText, NamedTextColor.AQUA),
                        plain("획득 뽑기권: " + formatNumber(st.ticketsFound) + "장", NamedTextColor.LIGHT_PURPLE)
                )
        ));

        // 슬롯 31: 내 지갑
        inv.setItem(31, simpleIcon(
                Material.SUNFLOWER,
                plainBold("내 지갑", NamedTextColor.YELLOW),
                List.of(
                        plain("연동 경제: " + getEconomyName(), NamedTextColor.GRAY),
                        plain("보유 잔고: ", NamedTextColor.GRAY).append(plain(formatMoney(getBalance(player)), NamedTextColor.GREEN))
                )
        ));

        // 슬롯 33: 시세 · 확률 도감
        inv.setItem(33, simpleIcon(
                Material.BOOK,
                plainBold("어종 시세 · 등급 확률표", NamedTextColor.AQUA),
                List.of(
                        plain("4종 기본가와 10.00m 잭팟 가격,", NamedTextColor.GRAY),
                        plain("5단계 길이 등급 확률을 확인합니다.", NamedTextColor.GRAY),
                        Component.empty(),
                        plain("▶ 클릭하여 보기", NamedTextColor.YELLOW)
                )
        ));

        inv.setItem(40, simpleIcon(Material.BARRIER, plain("닫기", NamedTextColor.RED), List.of()));
    }

    private void renderTopGui(FishGuiHolder holder) {
        Inventory inv = holder.getInventory();
        inv.clear();
        fillBackground(inv, Material.GRAY_STAINED_GLASS_PANE);

        inv.setItem(4, simpleIcon(Material.NETHER_STAR, plainBold("서버 최대어 명예의 전당 TOP 10", NamedTextColor.GOLD),
                List.of(plain("가장 거대한 물고기를 낚은 10인의 기록입니다!", NamedTextColor.GRAY))));

        int[] slots = {10, 11, 12, 13, 14, 19, 20, 21, 22, 23};
        for (int i = 0; i < slots.length; i++) {
            if (i < topRecords.size()) {
                FishRecord r = topRecords.get(i);
                FishSpecies sp = speciesMap.get(r.speciesKey);
                String spName = (sp != null) ? sp.displayName : r.speciesKey;
                Material mat = (sp != null) ? sp.material : Material.COD;
                GradeRule rule = gradeRules.get(r.grade);
                NamedTextColor rankColor = switch (i) {
                    case 0 -> NamedTextColor.GOLD;
                    case 1 -> NamedTextColor.AQUA;
                    case 2 -> NamedTextColor.GREEN;
                    default -> NamedTextColor.WHITE;
                };
                ItemStack icon = simpleIcon(
                        mat,
                        plainBold("#" + (i + 1) + "  " + r.playerName, rankColor),
                        List.of(
                                plain("어종: " + spName, NamedTextColor.WHITE),
                                plain("길이: " + formatLength(r.lengthCm), NamedTextColor.YELLOW),
                                plain("등급: ", NamedTextColor.GRAY).append(plainBold(rule.label, rule.color)),
                                plain("기본 가치: " + formatMoney(r.baseValue), NamedTextColor.GREEN)
                        )
                );
                if (i == 0) {
                    ItemMeta m = icon.getItemMeta();
                    if (m != null) {
                        m.setEnchantmentGlintOverride(true);
                        icon.setItemMeta(m);
                    }
                }
                inv.setItem(slots[i], icon);
            } else {
                inv.setItem(slots[i], simpleIcon(
                        Material.LIGHT_GRAY_STAINED_GLASS_PANE,
                        plain("#" + (i + 1) + "  비어 있음", NamedTextColor.DARK_GRAY),
                        List.of(plain("도전해서 이름을 올려 보세요!", NamedTextColor.GRAY))
                ));
            }
        }

        inv.setItem(31, simpleIcon(Material.OAK_DOOR, plain("◀ 수산시장으로", NamedTextColor.YELLOW), List.of()));
    }

    private void renderGuideGui(FishGuiHolder holder) {
        Inventory inv = holder.getInventory();
        inv.clear();
        fillBackground(inv, Material.GRAY_STAINED_GLASS_PANE);

        int[] spSlots = {10, 11, 12, 13};
        for (int i = 0; i < Math.min(spSlots.length, speciesOrder.size()); i++) {
            FishSpecies sp = speciesOrder.get(i);
            boolean isPop = sp.key.equals(popularSpeciesKey);
            List<Component> lore = List.of(
                    plain("50cm 기준가: " + formatMoney(sp.basePrice), NamedTextColor.WHITE),
                    plain("현재 인기 여부: " + (isPop ? "★ 오늘의 인기 어종!" : "일반"), isPop ? NamedTextColor.GOLD : NamedTextColor.DARK_GRAY),
                    plain("100cm 예시: " + formatMoney(calculateFishPrice(sp, 100, FishGrade.LARGE, isPop)), NamedTextColor.GREEN),
                    plain("300cm 희귀: " + formatMoney(calculateFishPrice(sp, 300, FishGrade.RARE, isPop)), NamedTextColor.LIGHT_PURPLE),
                    plain("600cm 전설: " + formatMoney(calculateFishPrice(sp, 600, FishGrade.LEGENDARY, isPop)), NamedTextColor.GOLD),
                    plain("10.00m 잭팟: " + formatMoney(calculateFishPrice(sp, 1000, FishGrade.LEGENDARY, isPop)), NamedTextColor.RED)
            );
            inv.setItem(spSlots[i], simpleIcon(
                    sp.material,
                    plainBold(sp.displayName + (isPop ? " ★" : ""), isPop ? NamedTextColor.GOLD : NamedTextColor.AQUA),
                    lore
            ));
        }

        List<Component> gradeLore = new ArrayList<>();
        for (FishGrade g : FishGrade.values()) {
            GradeRule r = gradeRules.get(g);
            String extra = (g == FishGrade.LEGENDARY) ? " (보너스 x" + formatMultiplier(legendaryBonus) + " + 전체 방송)" : "";
            gradeLore.add(plainBold(r.label, r.color)
                    .append(plain("  " + formatLength(r.minCm) + "~" + formatLength(r.maxCm)
                            + "  (" + Math.round(r.chance * 100) + "%)" + extra, NamedTextColor.WHITE)));
        }
        gradeLore.add(Component.empty());
        gradeLore.add(plain("※ 낚시 보물 인챈트 책 → 대장간 뽑기권 전환!", NamedTextColor.YELLOW));
        inv.setItem(15, simpleIcon(Material.PAPER, plainBold("5단계 길이 등급 & 확률", NamedTextColor.GOLD), gradeLore));

        inv.setItem(16, simpleIcon(Material.CLOCK, plainBold("가격 계산 공식", NamedTextColor.AQUA), List.of(
                plain("기본가 × (길이cm / 50)^1.15", NamedTextColor.WHITE),
                plain("× 전설 보너스(2.5배)", NamedTextColor.GOLD),
                plain("× 인기 어종(+30%)", NamedTextColor.GREEN)
        )));

        inv.setItem(22, simpleIcon(Material.OAK_DOOR, plain("◀ 수산시장으로", NamedTextColor.YELLOW), List.of()));
    }

    // =========================================================================
    // GUI 클릭 · 판매 처리
    // =========================================================================

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof FishGuiHolder) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof FishGuiHolder holder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (event.getClickedInventory() == null
                || !event.getClickedInventory().equals(event.getView().getTopInventory())) {
            return;
        }
        if (event.getClick() == ClickType.DOUBLE_CLICK) return;

        int slot = event.getSlot();
        switch (holder.type) {
            case MAIN -> {
                switch (slot) {
                    case 11 -> {
                        if (event.getClick() == ClickType.LEFT) {
                            sellAllFish(player, false);
                        } else if (event.getClick() == ClickType.SHIFT_LEFT) {
                            sellAllFish(player, true);
                        }
                        renderMainGui(holder, player);
                    }
                    case 13 -> {
                        sellHeldFish(player);
                        renderMainGui(holder, player);
                    }
                    case 15 -> openTopGui(player);
                    case 33 -> openGuideGui(player);
                    case 40 -> player.closeInventory();
                    default -> {
                    }
                }
            }
            case TOP10 -> {
                if (slot == 31) openMainGui(player);
            }
            case GUIDE -> {
                if (slot == 22) openMainGui(player);
            }
        }
    }

    private SellSummary inspectInventory(Player player) {
        int normalCount = 0;
        long normalValue = 0L;
        int legCount = 0;
        long legValue = 0L;

        for (ItemStack slot : player.getInventory().getStorageContents()) {
            MegaFishData data = readMegaFish(slot);
            if (data == null) continue;
            long val = calculateFishPrice(data.species, data.lengthCm, data.grade, true) * slot.getAmount();
            if (data.grade == FishGrade.LEGENDARY) {
                legCount += slot.getAmount();
                legValue += val;
            } else {
                normalCount += slot.getAmount();
                normalValue += val;
            }
        }
        return new SellSummary(normalCount, normalValue, legCount, legValue);
    }

    private void sellAllFish(Player player, boolean includeLegendary) {
        ItemStack[] storage = player.getInventory().getStorageContents();
        Map<Integer, ItemStack> rollback = new HashMap<>();
        int totalCount = 0;
        long totalEarned = 0L;

        for (int i = 0; i < storage.length; i++) {
            ItemStack item = storage[i];
            MegaFishData data = readMegaFish(item);
            if (data == null) continue;
            if (!includeLegendary && data.grade == FishGrade.LEGENDARY) continue;

            long val = calculateFishPrice(data.species, data.lengthCm, data.grade, true) * item.getAmount();
            rollback.put(i, item.clone());
            totalCount += item.getAmount();
            totalEarned += val;
            storage[i] = null;
        }

        if (totalCount <= 0) {
            player.sendMessage(errorMsg(includeLegendary ? "판매할 MegaFish 물고기가 없습니다." : "판매할 일반~희귀 물고기가 없습니다. (전설 등급은 Shift+좌클릭!)"));
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1.0f);
            return;
        }

        player.getInventory().setStorageContents(storage);
        EconomyResult res = deposit(player, totalEarned);
        if (!res.success()) {
            for (Map.Entry<Integer, ItemStack> e : rollback.entrySet()) {
                player.getInventory().setItem(e.getKey(), e.getValue());
            }
            player.sendMessage(errorMsg("입금 실패로 물고기를 모두 돌려드렸습니다: " + res.errorMessage()));
            return;
        }

        PlayerStats stats = getStats(player.getUniqueId());
        stats.soldCount += totalCount;
        stats.totalEarned += totalEarned;
        dataDirty = true;

        player.sendMessage(Component.text("[수산시장] ", NamedTextColor.AQUA, TextDecoration.BOLD)
                .append(plain("물고기 총 " + totalCount + "마리 판매 완료! ", NamedTextColor.WHITE))
                .append(plain("+" + formatMoney(totalEarned), NamedTextColor.GREEN))
                .append(plain(" (잔고: " + formatMoney(getBalance(player)) + ")", NamedTextColor.GRAY)));
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.55f, 1.35f);
    }

    private void sellHeldFish(Player player) {
        ItemStack hand = player.getInventory().getItemInMainHand();
        MegaFishData data = readMegaFish(hand);
        if (data == null) {
            player.sendMessage(errorMsg("손에 판매할 MegaFish 물고기를 들고 클릭해 주세요!"));
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1.0f);
            return;
        }

        ItemStack backup = hand.clone();
        int count = hand.getAmount();
        long earned = calculateFishPrice(data.species, data.lengthCm, data.grade, true) * count;
        player.getInventory().setItemInMainHand(null);

        EconomyResult res = deposit(player, earned);
        if (!res.success()) {
            player.getInventory().setItemInMainHand(backup);
            player.sendMessage(errorMsg("입금 실패로 물고기를 돌려드렸습니다: " + res.errorMessage()));
            return;
        }

        PlayerStats stats = getStats(player.getUniqueId());
        stats.soldCount += count;
        stats.totalEarned += earned;
        dataDirty = true;

        GradeRule rule = gradeRules.get(data.grade);
        player.sendMessage(Component.text("[개별 판매] ", NamedTextColor.GREEN)
                .append(plain("[" + rule.label + "] " + data.species.displayName + " " + formatLength(data.lengthCm) + " ×" + count + " ", NamedTextColor.WHITE))
                .append(plain("+" + formatMoney(earned), NamedTextColor.GREEN))
                .append(plain(" (잔고: " + formatMoney(getBalance(player)) + ")", NamedTextColor.GRAY)));
        player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 1.2f);
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        if (usingVault) return;
        UUID uuid = event.getPlayer().getUniqueId();
        if (!internalBalances.containsKey(uuid)) {
            internalBalances.put(uuid, internalStartingBalance);
            dataDirty = true;
        }
    }

    // =========================================================================
    // 명령어 처리 (/낚시, /낚시순위, /낚시npc, /낚시관리)
    // =========================================================================

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        return switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "fish" -> handleFishCmd(sender);
            case "fishtop" -> handleTopCmd(sender);
            case "fishnpc" -> handleNpcCmd(sender, args);
            case "fishadmin" -> handleAdminCmd(sender, args);
            default -> false;
        };
    }

    private boolean handleFishCmd(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(errorMsg("게임 내 플레이어만 수산시장을 열 수 있습니다."));
            return true;
        }
        if (!allowUserCommand) {
            player.sendMessage(Component.text("[수산시장] ", NamedTextColor.AQUA)
                    .append(Component.text("마을의 낚시꾼 NPC를 우클릭하여 이용해 주세요!", NamedTextColor.YELLOW)));
            if (player.hasPermission("megafish.admin")) {
                player.sendMessage(Component.text("  (OP 안내: /낚시npc 소환 또는 config.yml의 npc.allow-user-command: true)", NamedTextColor.GRAY));
            }
            return true;
        }
        openMainGui(player);
        return true;
    }

    private boolean handleTopCmd(CommandSender sender) {
        sender.sendMessage(Component.text("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━", NamedTextColor.DARK_GRAY));
        sender.sendMessage(Component.text("[서버 최대어 TOP 10]", NamedTextColor.GOLD, TextDecoration.BOLD));
        if (topRecords.isEmpty()) {
            sender.sendMessage(Component.text("  아직 기록된 대물이 없습니다.", NamedTextColor.GRAY));
        } else {
            for (int i = 0; i < topRecords.size(); i++) {
                FishRecord r = topRecords.get(i);
                FishSpecies sp = speciesMap.get(r.speciesKey);
                String spName = (sp != null) ? sp.displayName : r.speciesKey;
                GradeRule rule = gradeRules.get(r.grade);
                sender.sendMessage(Component.text("  #" + (i + 1) + " ", i == 0 ? NamedTextColor.GOLD : NamedTextColor.GRAY)
                        .append(Component.text(r.playerName + " - ", NamedTextColor.WHITE))
                        .append(Component.text("[" + rule.label + "] ", rule.color))
                        .append(Component.text(spName + " " + formatLength(r.lengthCm), NamedTextColor.YELLOW)));
            }
        }
        sender.sendMessage(Component.text("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━", NamedTextColor.DARK_GRAY));
        return true;
    }

    private boolean handleNpcCmd(CommandSender sender, String[] args) {
        if (!sender.hasPermission("megafish.admin")) {
            sender.sendMessage(errorMsg("OP 전용 명령어입니다."));
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(errorMsg("게임 내 플레이어만 NPC를 소환·제거할 수 있습니다."));
            return true;
        }
        if (args.length == 0) {
            player.sendMessage(errorMsg("사용법: /낚시npc <소환|제거>"));
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "spawn", "소환" -> spawnFishNpc(player);
            case "remove", "제거" -> removeLookedFishNpc(player);
            default -> player.sendMessage(errorMsg("사용법: /낚시npc <소환|제거>"));
        }
        return true;
    }

    private boolean handleAdminCmd(CommandSender sender, String[] args) {
        if (!sender.hasPermission("megafish.admin")) {
            sender.sendMessage(errorMsg("OP 전용 명령어입니다."));
            return true;
        }
        if (args.length == 0) {
            sender.sendMessage(errorMsg("사용법: /낚시관리 <인기변경|리로드|티켓지급|물고기지급>"));
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "popular", "인기변경" -> {
                rotatePopularSpecies(true);
                sender.sendMessage(Component.text("[관리자] 오늘의 인기 어종을 변경했습니다.", NamedTextColor.GREEN));
            }
            case "reload", "리로드" -> {
                reloadConfig();
                loadSettings();
                loadSpeciesAndGrades();
                if (!speciesMap.containsKey(popularSpeciesKey)) {
                    popularSpeciesKey = speciesOrder.getFirst().key;
                }
                sender.sendMessage(Component.text("[관리자] MegaFish config.yml을 다시 불러왔습니다.", NamedTextColor.GREEN));
            }
            case "ticket", "티켓지급" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(errorMsg("게임 내 플레이어만 받을 수 있습니다."));
                    return true;
                }
                int count = 1;
                if (args.length >= 2) {
                    try {
                        count = Math.max(1, Math.min(64, Integer.parseInt(args[1])));
                    } catch (NumberFormatException ignored) {
                    }
                }
                player.getInventory().addItem(createForgeTicket(count));
                player.sendMessage(Component.text("[관리자] 대장간 각인 뽑기권 " + count + "장을 지급했습니다.", NamedTextColor.GREEN));
            }
            case "givefish", "물고기지급" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(errorMsg("게임 내 플레이어만 받을 수 있습니다."));
                    return true;
                }
                if (args.length < 3) {
                    player.sendMessage(errorMsg("사용법: /낚시관리 물고기지급 <cod|salmon|pufferfish|tropical_fish> <길이cm>"));
                    return true;
                }
                FishSpecies sp = speciesMap.get(args[1].toLowerCase(Locale.ROOT));
                if (sp == null) {
                    player.sendMessage(errorMsg("알 수 없는 어종입니다: " + args[1]));
                    return true;
                }
                int cm;
                try {
                    cm = (int) clampLong(Long.parseLong(args[2]), 1L, 1000L);
                } catch (NumberFormatException e) {
                    player.sendMessage(errorMsg("길이는 1~1000 사이 숫자로 입력하세요."));
                    return true;
                }
                FishGrade grade = gradeFromLength(cm);
                player.getInventory().addItem(createMegaFishItem(sp, grade, cm, player.getName()));
                player.sendMessage(Component.text("[관리자] " + sp.displayName + " " + formatLength(cm) + " 지급 완료!", NamedTextColor.GREEN));
            }
            default -> sender.sendMessage(errorMsg("사용법: /낚시관리 <인기변경|리로드|티켓지급|물고기지급>"));
        }
        return true;
    }

    private FishGrade gradeFromLength(int cm) {
        if (cm >= gradeRules.get(FishGrade.LEGENDARY).minCm) return FishGrade.LEGENDARY;
        if (cm >= gradeRules.get(FishGrade.RARE).minCm) return FishGrade.RARE;
        if (cm >= gradeRules.get(FishGrade.GIANT).minCm) return FishGrade.GIANT;
        if (cm >= gradeRules.get(FishGrade.LARGE).minCm) return FishGrade.LARGE;
        return FishGrade.NORMAL;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("megafish.admin")) return List.of();
        String name = command.getName().toLowerCase(Locale.ROOT);
        if (name.equals("fishnpc") && args.length == 1) {
            String p = args[0].toLowerCase(Locale.ROOT);
            return List.of("소환", "제거").stream().filter(s -> s.startsWith(p)).toList();
        }
        if (name.equals("fishadmin")) {
            if (args.length == 1) {
                String p = args[0].toLowerCase(Locale.ROOT);
                return List.of("인기변경", "리로드", "티켓지급", "물고기지급").stream().filter(s -> s.startsWith(p)).toList();
            }
            if (args.length == 2 && (args[0].equals("물고기지급") || args[0].equalsIgnoreCase("givefish"))) {
                String p = args[1].toLowerCase(Locale.ROOT);
                return speciesOrder.stream().map(s -> s.key).filter(k -> k.startsWith(p)).toList();
            }
            if (args.length == 3 && (args[0].equals("물고기지급") || args[0].equalsIgnoreCase("givefish"))) {
                return List.of("50", "150", "450", "1000");
            }
        }
        return List.of();
    }

    // =========================================================================
    // 공통 포맷 · 도우미
    // =========================================================================

    private void fillBackground(Inventory inv, Material mat) {
        ItemStack pane = simpleIcon(mat, Component.text(" "), List.of());
        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, pane);
        }
    }

    private ItemStack simpleIcon(Material mat, Component name, List<Component> lore) {
        ItemStack stack = new ItemStack(mat);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(name);
            if (!lore.isEmpty()) meta.lore(lore);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private Component plain(String text, NamedTextColor color) {
        return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
    }

    private Component plainBold(String text, NamedTextColor color) {
        return Component.text(text, color, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false);
    }

    private Component errorMsg(String msg) {
        return Component.text("[오류] " + msg, NamedTextColor.RED);
    }

    private String formatNumber(long value) {
        return String.format(Locale.KOREA, "%,d", value);
    }

    private String formatMoney(double value) {
        if (usingVault && useVaultFormat) return VaultEconomyBridge.format(value);
        return formatNumber(Math.round(value)) + currencyUnit;
    }

    private String formatLength(int cm) {
        if (cm >= 100) {
            return String.format(Locale.ROOT, "%.2fm", cm / 100.0);
        }
        return cm + "cm";
    }

    private String formatMultiplier(double mult) {
        if (Math.abs(mult - Math.rint(mult)) < 0.001) {
            return String.format(Locale.ROOT, "%.0f", mult);
        }
        return String.format(Locale.ROOT, "%.2f", mult);
    }

    private String formatTimeUntilSix(long rawTime) {
        long timeOfDay = Math.floorMod(rawTime, TICKS_PER_DAY);
        long ticksLeft = (timeOfDay == 0L) ? TICKS_PER_DAY : (TICKS_PER_DAY - timeOfDay);
        long realSec = ticksLeft / 20L;
        return String.format(Locale.ROOT, "%d분 %02d초", realSec / 60L, realSec % 60L);
    }

    private double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }

    private long clampLong(long v, long min, long max) {
        return Math.max(min, Math.min(max, v));
    }

    // =========================================================================
    // 내부 데이터 모델
    // =========================================================================

    private enum FishGrade {
        NORMAL, LARGE, GIANT, RARE, LEGENDARY;

        static FishGrade fromName(String raw) {
            if (raw == null) return NORMAL;
            try {
                return valueOf(raw.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return NORMAL;
            }
        }
    }

    private enum GuiType {
        MAIN, TOP10, GUIDE
    }

    private record FishSpecies(String key, Material material, String displayName, long basePrice) {
    }

    private record GradeRule(FishGrade grade, String label, int minCm, int maxCm, double chance, NamedTextColor color) {
    }

    private record CaughtFishResult(FishSpecies species, FishGrade grade, int lengthCm) {
    }

    private record MegaFishData(FishSpecies species, int lengthCm, FishGrade grade) {
    }

    private record SellSummary(int normalCount, long normalValue, int legendaryCount, long legendaryValue) {
    }

    private record FishRecord(String playerUuid, String playerName, String speciesKey, int lengthCm,
                              FishGrade grade, long baseValue, long caughtAtMillis) {
    }

    private static final class PlayerStats {
        long caughtCount;
        long soldCount;
        long totalEarned;
        int bestLengthCm;
        String bestSpeciesKey;
        long ticketsFound;

        PlayerStats(long caughtCount, long soldCount, long totalEarned, int bestLengthCm,
                    String bestSpeciesKey, long ticketsFound) {
            this.caughtCount = caughtCount;
            this.soldCount = soldCount;
            this.totalEarned = totalEarned;
            this.bestLengthCm = bestLengthCm;
            this.bestSpeciesKey = bestSpeciesKey;
            this.ticketsFound = ticketsFound;
        }
    }

    private static final class FishGuiHolder implements InventoryHolder {
        final GuiType type;
        private Inventory inventory;

        FishGuiHolder(GuiType type) {
            this.type = type;
        }

        void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
