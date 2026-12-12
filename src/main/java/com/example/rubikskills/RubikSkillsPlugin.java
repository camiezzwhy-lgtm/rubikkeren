package com.example.rubikskills;

import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.*;

public class RubikSkillsPlugin extends JavaPlugin implements Listener {

    private static final int WAND_CUSTOM_MODEL_DATA = 1001;

    private record RubikFace(Material fallbackBlock, Particle.DustOptions dust) {}

    private static final List<RubikFace> RUBIK_FACES = List.of(
            new RubikFace(Material.RED_CONCRETE, new Particle.DustOptions(Color.fromRGB(220, 38, 38), 1.2f)),
            new RubikFace(Material.BLUE_CONCRETE, new Particle.DustOptions(Color.fromRGB(37, 99, 235), 1.2f)),
            new RubikFace(Material.GREEN_CONCRETE, new Particle.DustOptions(Color.fromRGB(22, 163, 74), 1.2f)),
            new RubikFace(Material.YELLOW_CONCRETE, new Particle.DustOptions(Color.fromRGB(250, 204, 21), 1.2f)),
            new RubikFace(Material.ORANGE_CONCRETE, new Particle.DustOptions(Color.fromRGB(249, 115, 22), 1.2f)),
            new RubikFace(Material.WHITE_CONCRETE, new Particle.DustOptions(Color.fromRGB(248, 250, 252), 1.2f))
    );

    private final Map<UUID, Long> lastRightClick = new HashMap<>();
    private final Map<UUID, Integer> rightClickCount = new HashMap<>();
    private final Map<UUID, Long> cooldowns = new HashMap<>();
    private final Map<UUID, Boolean> skill3Active = new HashMap<>();
    private final Map<UUID, Location> skill3Center = new HashMap<>();
    private final Map<UUID, Integer> skill3Pulses = new HashMap<>();

    @Override
    public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
    }

    public ItemStack createRubikWand() {
        ItemStack item = new ItemStack(Material.BLAZE_ROD);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text("§6§lRubik Cube Core"));
            meta.setCustomModelData(WAND_CUSTOM_MODEL_DATA);
            meta.lore(List.of(
                    Component.text("§eR + R §7: Rubik Barrage"),
                    Component.text("§eSneak + R (spam) §7: Rubik Burst"),
                    Component.text("§eSneak + L §7lalu §eL §7: Giant Rubik Scramble")
            ));
            item.setItemMeta(meta);
        }
        return item;
    }

    private boolean isRubikWand(ItemStack item) {
        if (item == null || item.getType() != Material.BLAZE_ROD || !item.hasItemMeta()) return false;
        ItemMeta meta = item.getItemMeta();
        return meta.hasCustomModelData() && meta.getCustomModelData() == WAND_CUSTOM_MODEL_DATA;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) return true;
        if (!player.hasPermission("rubikskills.use")) {
            player.sendMessage("§cKamu tidak punya izin.");
            return true;
        }
        player.getInventory().addItem(createRubikWand());
        player.sendMessage("§aRubik Cube Core diberikan!");
        return true;
    }

    private boolean checkCooldown(Player player, long cooldownMillis) {
        long now = System.currentTimeMillis();
        long until = cooldowns.getOrDefault(player.getUniqueId(), 0L);
        if (now < until) {
            double remaining = (until - now) / 1000.0;
            player.sendActionBar(Component.text(
                    String.format("§cYou must wait %.1f seconds before casting this spell", remaining)
            ));
            return false;
        }
        cooldowns.put(player.getUniqueId(), now + cooldownMillis);
        return true;
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        Player player = event.getPlayer();
        if (!isRubikWand(player.getInventory().getItemInMainHand())) return;

        Action action = event.getAction();
        boolean isRight = action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK;
        boolean isLeft = action == Action.LEFT_CLICK_AIR || action == Action.LEFT_CLICK_BLOCK;
        if (!isRight && !isLeft) return;

        UUID uuid = player.getUniqueId();
        long now = System.currentTimeMillis();

        if (isLeft && !player.isSneaking() && Boolean.TRUE.equals(skill3Active.get(uuid))) {
            event.setCancelled(true);
            triggerSkill3Pulse(player);
            return;
        }

        if (isLeft && player.isSneaking()) {
            event.setCancelled(true);
            if (checkCooldown(player, 12_000L)) {
                startSkill3GiantRubik(player);
            }
            return;
        }

        if (isRight && player.isSneaking()) {
            event.setCancelled(true);
            triggerSkill2Burst(player);
            return;
        }

        if (isRight) {
            long prev = lastRightClick.getOrDefault(uuid, 0L);
            int count = (now - prev <= 500L) ? rightClickCount.getOrDefault(uuid, 0) + 1 : 1;
            lastRightClick.put(uuid, now);
            rightClickCount.put(uuid, count);

            if (count >= 2) {
                event.setCancelled(true);
                rightClickCount.put(uuid, 0);
                if (checkCooldown(player, 10_000L)) {
                    triggerSkill1Barrage(player);
                }
            }
        }
    }

    private void spawnDamagePopup(Location loc, double damage) {
        TextDisplay popup = loc.getWorld().spawn(loc.clone().add(0, 1.3, 0), TextDisplay.class, td -> {
            td.text(Component.text("§e§l-" + Math.round(damage)));
            td.setBillboard(Display.Billboard.CENTER);
            td.setShadowed(true);
        });
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (popup.isValid()) popup.remove();
        }, 18L);
    }

    private BlockDisplay spawnCube(Location loc, RubikFace face, float scale) {
        return loc.getWorld().spawn(loc, BlockDisplay.class, display -> {
            display.setBlock(face.fallbackBlock().createBlockData());
            display.setInterpolationDuration(3);
            display.setInterpolationDelay(0);
            display.setTransformation(new Transformation(
                    new Vector3f(-scale / 2f, -scale / 2f, -scale / 2f),
                    new AxisAngle4f(0, 0, 1, 0),
                    new Vector3f(scale, scale, scale),
                    new AxisAngle4f(0, 0, 1, 0)
            ));
        });
    }

    private void triggerSkill1Barrage(Player player) {
        Location origin = player.getEyeLocation().add(0, 1.5, 0);
        Vector dir = player.getLocation().getDirection().normalize();

        new BukkitRunnable() {
            int ticks = 0;

            @Override
            public void run() {
                if (ticks >= 16 || !player.isOnline()) {
                    cancel();
                    return;
                }
                RubikFace face = RUBIK_FACES.get(ticks % RUBIK_FACES.size());
                Vector jitter = new Vector(
                        (Math.random() - 0.5) * 0.35,
                        (Math.random() - 0.5) * 0.25,
                        (Math.random() - 0.5) * 0.35
                );
                Vector vel = dir.clone().add(jitter).normalize().multiply(1.35);
                Location spawnLoc = origin.clone().add(vel.clone().multiply(0.6));
                BlockDisplay cube = spawnCube(spawnLoc, face, 0.45f);

                new BukkitRunnable() {
                    int life = 0;

                    @Override
                    public void run() {
                        if (life >= 25 || !cube.isValid()) {
                            cube.remove();
                            cancel();
                            return;
                        }
                        Location next = cube.getLocation().add(vel);
                        cube.teleport(next);
                        next.getWorld().spawnParticle(Particle.REDSTONE, next, 4, 0.15, 0.15, 0.15, face.dust());

                        for (LivingEntity target : next.getNearbyLivingEntities(1.5)) {
                            if (!target.equals(player)) {
                                double dmg = 4.0;
                                target.damage(dmg, player);
                                spawnDamagePopup(target.getLocation(), dmg);
                                cube.remove();
                                cancel();
                                return;
                            }
                        }
                        life++;
                    }
                }.runTaskTimer(RubikSkillsPlugin.this, 0L, 1L);

                ticks++;
            }
        }.runTaskTimer(this, 0L, 2L);
    }

    private void triggerSkill2Burst(Player player) {
        Location center = player.getLocation().add(player.getLocation().getDirection().multiply(2.2)).add(0, 1.0, 0);
        RubikFace face = RUBIK_FACES.get(new Random().nextInt(RUBIK_FACES.size()));
        BlockDisplay cube = spawnCube(center, face, 0.75f);

        center.getWorld().spawnParticle(Particle.REDSTONE, center, 22, 0.7, 0.7, 0.7, face.dust());
        center.getWorld().spawnParticle(Particle.CLOUD, center, 8, 0.5, 0.5, 0.5, 0.02);
        center.getWorld().playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 0.5f, 1.4f);

        for (LivingEntity entity : center.getNearbyLivingEntities(3.2)) {
            if (!entity.equals(player)) {
                double dmg = 6.0;
                entity.damage(dmg, player);
                spawnDamagePopup(entity.getLocation(), dmg);
                entity.setVelocity(entity.getLocation().toVector().subtract(center.toVector()).normalize().multiply(0.45).setY(0.25));
            }
        }

        Bukkit.getScheduler().runTaskLater(this, cube::remove, 8L);
    }

    private void startSkill3GiantRubik(Player player) {
        UUID uuid = player.getUniqueId();
        Location center = player.getLocation().add(0, 6.0, 0);
        skill3Active.put(uuid, true);
        skill3Center.put(uuid, center);
        skill3Pulses.put(uuid, 10);

        List<BlockDisplay> parts = new ArrayList<>();
        float miniScale = 0.8f;
        for (int x = -1; x <= 1; x++) {
            for (int y = -1; y <= 1; y++) {
                for (int z = -1; z <= 1; z++) {
                    RubikFace face = RUBIK_FACES.get(Math.abs(x + y * 2 + z * 3) % RUBIK_FACES.size());
                    Location pLoc = center.clone().add(x * miniScale, y * miniScale, z * miniScale);
                    parts.add(spawnCube(pLoc, face, miniScale));
                }
            }
        }

        player.sendActionBar(Component.text("§bSCRAMBLE 10/10 §7| §eTekan L untuk serangan beruntun!"));

        new BukkitRunnable() {
            int ticks = 0;

            @Override
            public void run() {
                if (ticks >= 140 || !Boolean.TRUE.equals(skill3Active.get(uuid))) {
                    parts.forEach(Entity::remove);
                    skill3Active.put(uuid, false);
                    cancel();
                    return;
                }
                float angle = ticks * 0.08f;
                Quaternionf rot = new Quaternionf().rotationXYZ(angle, angle * 0.7f, 0f);
                for (BlockDisplay part : parts) {
                    if (part.isValid()) {
                        Transformation t = part.getTransformation();
                        part.setTransformation(new Transformation(t.getTranslation(), rot, t.getScale(), new AxisAngle4f()));
                    }
                }
                ticks++;
            }
        }.runTaskTimer(this, 0L, 1L);
    }

    private void triggerSkill3Pulse(Player player) {
        UUID uuid = player.getUniqueId();
        int leftPulses = skill3Pulses.getOrDefault(uuid, 0);
        if (leftPulses <= 0) {
            skill3Active.put(uuid, false);
            return;
        }
        leftPulses--;
        skill3Pulses.put(uuid, leftPulses);
        player.sendActionBar(Component.text("§bSCRAMBLE " + leftPulses + "/10"));
        if (leftPulses == 0) {
            skill3Active.put(uuid, false);
        }

        Location center = skill3Center.getOrDefault(uuid, player.getLocation().add(0, 6.0, 0));
        RubikFace face = RUBIK_FACES.get(new Random().nextInt(RUBIK_FACES.size()));
        center.getWorld().spawnParticle(Particle.REDSTONE, center.clone().add(0, -2.5, 0), 40, 2.5, 2.0, 2.5, face.dust());
        center.getWorld().playSound(center, Sound.BLOCK_ANVIL_LAND, 0.6f, 1.5f);

        for (LivingEntity entity : center.clone().add(0, -4.5, 0).getNearbyLivingEntities(6.0)) {
            if (!entity.equals(player)) {
                double dmg = 10.0;
                entity.damage(dmg, player);
                spawnDamagePopup(entity.getLocation(), dmg);
            }
        }
    }
}
