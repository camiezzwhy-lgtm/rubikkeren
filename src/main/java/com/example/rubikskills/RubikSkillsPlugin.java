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

    private record RubikFace(Material blockMaterial, Particle.DustOptions dust) {}

    private static final List<RubikFace> RUBIK_FACES = List.of(
            new RubikFace(Material.RED_CONCRETE, new Particle.DustOptions(Color.fromRGB(220, 38, 38), 1.35f)),
            new RubikFace(Material.BLUE_CONCRETE, new Particle.DustOptions(Color.fromRGB(37, 99, 235), 1.35f)),
            new RubikFace(Material.GREEN_CONCRETE, new Particle.DustOptions(Color.fromRGB(22, 163, 74), 1.35f)),
            new RubikFace(Material.YELLOW_CONCRETE, new Particle.DustOptions(Color.fromRGB(250, 204, 21), 1.35f)),
            new RubikFace(Material.ORANGE_CONCRETE, new Particle.DustOptions(Color.fromRGB(249, 115, 22), 1.35f)),
            new RubikFace(Material.WHITE_CONCRETE, new Particle.DustOptions(Color.fromRGB(248, 250, 252), 1.35f))
    );

    private final Map<UUID, Long> lastRightClick = new HashMap<>();
    private final Map<UUID, Integer> rightClickCount = new HashMap<>();
    private final Map<UUID, Long> skill1Cooldown = new HashMap<>();
    private final Map<UUID, Long> skill3Cooldown = new HashMap<>();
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
                    Component.text("§eS + R §7: Rubik Burst"),
                    Component.text("§eS + L §7lalu §eL §7: Scramble")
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

    private boolean checkCooldown(Player player, Map<UUID, Long> map, long cooldownMillis) {
        long now = System.currentTimeMillis();
        long until = map.getOrDefault(player.getUniqueId(), 0L);
        if (now < until) {
            double remaining = (until - now) / 1000.0;
            player.sendActionBar(Component.text(
                    String.format("§cYou must wait %.1f seconds before casting this spell", remaining)
            ));
            return false;
        }
        map.put(player.getUniqueId(), now + cooldownMillis);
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
            if (checkCooldown(player, skill3Cooldown, 12_000L)) {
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
            int count = (now - prev <= 450L) ? rightClickCount.getOrDefault(uuid, 0) + 1 : 1;
            lastRightClick.put(uuid, now);
            rightClickCount.put(uuid, count);

            if (count >= 2) {
                event.setCancelled(true);
                rightClickCount.put(uuid, 0);
                if (checkCooldown(player, skill1Cooldown, 10_000L)) {
                    triggerSkill1Barrage(player);
                }
            }
        }
    }

    private void spawnDamagePopup(Location loc, double damage) {
        if (loc.getWorld() == null) return;
        TextDisplay popup = loc.getWorld().spawn(loc.clone().add(0, 1.35, 0), TextDisplay.class, td -> {
            td.text(Component.text("§e" + Math.round(damage)));
            td.setBillboard(Display.Billboard.CENTER);
            td.setShadowed(true);
        });
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (popup.isValid()) popup.remove();
        }, 16L);
    }

    private BlockDisplay spawnCube(Location loc, RubikFace face, float scale) {
        return loc.getWorld().spawn(loc, BlockDisplay.class, display -> {
            display.setBlock(face.blockMaterial().createBlockData());
            display.setInterpolationDuration(2);
            display.setInterpolationDelay(0);
            display.setTransformation(new Transformation(
                    new Vector3f(-scale / 2f, -scale / 2f, -scale / 2f),
                    new AxisAngle4f(0, 0, 1, 0),
                    new Vector3f(scale, scale, scale),
                    new AxisAngle4f(0, 0, 1, 0)
            ));
        });
    }

    private void spawnRainbowBurstParticles(Location loc, int count, double spread) {
        if (loc.getWorld() == null) return;
        for (int i = 0; i < count; i++) {
            RubikFace f = RUBIK_FACES.get(i % RUBIK_FACES.size());
            loc.getWorld().spawnParticle(Particle.REDSTONE, loc, 2, spread, spread, spread, f.dust());
        }
    }

    private void triggerSkill1Barrage(Player player) {
        Location origin = player.getEyeLocation().add(0, 2.2, 0);
        Vector aimDir = player.getLocation().getDirection().normalize();
        player.playSound(player.getLocation(), Sound.ENTITY_ENDER_DRAGON_FLAP, 0.8f, 1.5f);

        new BukkitRunnable() {
            int ticks = 0;

            @Override
            public void run() {
                if (ticks >= 18 || !player.isOnline()) {
                    cancel();
                    return;
                }
                RubikFace face = RUBIK_FACES.get(ticks % RUBIK_FACES.size());
                Vector sideOffset = new Vector(
                        (Math.random() - 0.5) * 1.4,
                        (Math.random() - 0.2) * 0.8,
                        (Math.random() - 0.5) * 1.4
                );
                Location startLoc = origin.clone().add(sideOffset);
                Vector vel = aimDir.clone().add(new Vector(
                        (Math.random() - 0.5) * 0.22,
                        -0.12 + (Math.random() - 0.5) * 0.12,
                        (Math.random() - 0.5) * 0.22
                )).normalize().multiply(1.25);

                BlockDisplay cube = spawnCube(startLoc, face, 0.42f);
                startLoc.getWorld().playSound(startLoc, Sound.BLOCK_WOOD_PLACE, 0.5f, 1.6f);

                new BukkitRunnable() {
                    int life = 0;

                    @Override
                    public void run() {
                        if (life >= 28 || !cube.isValid()) {
                            cube.remove();
                            cancel();
                            return;
                        }
                        Location next = cube.getLocation().add(vel);
                        cube.teleport(next);

                        float rotAngle = life * 0.35f;
                        Quaternionf rot = new Quaternionf().rotationXYZ(rotAngle, rotAngle * 0.8f, rotAngle * 0.4f);
                        Transformation t = cube.getTransformation();
                        cube.setTransformation(new Transformation(t.getTranslation(), rot, t.getScale(), new Quaternionf()));

                        next.getWorld().spawnParticle(Particle.REDSTONE, next, 3, 0.14, 0.14, 0.14, face.dust());

                        for (LivingEntity target : next.getNearbyLivingEntities(1.5)) {
                            if (!target.equals(player)) {
                                double dmg = 4.0;
                                target.damage(dmg, player);
                                spawnDamagePopup(target.getLocation(), dmg);
                                spawnRainbowBurstParticles(next, 12, 0.35);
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
        Location center = player.getLocation()
                .add(player.getLocation().getDirection().multiply(2.4))
                .add(0, 1.1, 0);
        Random random = new Random();

        center.getWorld().playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 0.65f, 1.35f);
        spawnRainbowBurstParticles(center, 24, 0.85);

        List<BlockDisplay> shards = new ArrayList<>();
        List<Vector> velocities = new ArrayList<>();

        for (int i = 0; i < 8; i++) {
            RubikFace face = RUBIK_FACES.get(random.nextInt(RUBIK_FACES.size()));
            BlockDisplay shard = spawnCube(center, face, 0.48f);
            Vector v = new Vector(
                    (random.nextDouble() - 0.5) * 0.9,
                    0.15 + random.nextDouble() * 0.45,
                    (random.nextDouble() - 0.5) * 0.9
            );
            shards.add(shard);
            velocities.add(v);
        }

        for (LivingEntity entity : center.getNearbyLivingEntities(3.4)) {
            if (!entity.equals(player)) {
                double dmg = 6.0;
                entity.damage(dmg, player);
                spawnDamagePopup(entity.getLocation(), dmg);
                Vector push = entity.getLocation().toVector().subtract(center.toVector()).normalize().multiply(0.55).setY(0.25);
                entity.setVelocity(push);
            }
        }

        new BukkitRunnable() {
            int step = 0;

            @Override
            public void run() {
                if (step >= 7) {
                    shards.forEach(Entity::remove);
                    cancel();
                    return;
                }
                for (int i = 0; i < shards.size(); i++) {
                    BlockDisplay s = shards.get(i);
                    if (s.isValid()) {
                        s.teleport(s.getLocation().add(velocities.get(i)));
                        float a = (step + 1) * 0.45f;
                        Quaternionf rot = new Quaternionf().rotationXYZ(a, a * 0.7f, 0f);
                        Transformation t = s.getTransformation();
                        s.setTransformation(new Transformation(t.getTranslation(), rot, t.getScale(), new Quaternionf()));
                    }
                }
                step++;
            }
        }.runTaskTimer(this, 0L, 1L);
    }

    private void startSkill3GiantRubik(Player player) {
        UUID uuid = player.getUniqueId();
        Location center = player.getLocation().add(player.getLocation().getDirection().multiply(4.0)).add(0, 6.5, 0);
        skill3Active.put(uuid, true);
        skill3Center.put(uuid, center);
        skill3Pulses.put(uuid, 10);

        List<BlockDisplay> parts = new ArrayList<>();
        float miniScale = 0.85f;
        for (int x = -1; x <= 1; x++) {
            for (int y = -1; y <= 1; y++) {
                for (int z = -1; z <= 1; z++) {
                    RubikFace face = RUBIK_FACES.get(Math.abs(x * 3 + y * 5 + z * 7) % RUBIK_FACES.size());
                    Location pLoc = center.clone().add(x * miniScale, y * miniScale, z * miniScale);
                    parts.add(spawnCube(pLoc, face, miniScale));
                }
            }
        }

        player.sendActionBar(Component.text("§bSCRAMBLE 10/10"));
        center.getWorld().playSound(center, Sound.BLOCK_END_PORTAL_SPAWN, 0.7f, 1.3f);
        spawnRainbowBurstParticles(center, 30, 1.6);

        new BukkitRunnable() {
            int ticks = 0;

            @Override
            public void run() {
                if (ticks >= 160 || !Boolean.TRUE.equals(skill3Active.get(uuid))) {
                    parts.forEach(Entity::remove);
                    skill3Active.put(uuid, false);
                    cancel();
                    return;
                }
                float angle = ticks * 0.09f;
                Quaternionf rot = new Quaternionf().rotationXYZ(angle, angle * 0.75f, angle * 0.25f);
                for (BlockDisplay part : parts) {
                    if (part.isValid()) {
                        Transformation t = part.getTransformation();
                        part.setTransformation(new Transformation(t.getTranslation(), rot, t.getScale(), new Quaternionf()));
                    }
                }
                if (ticks % 4 == 0) {
                    spawnRainbowBurstParticles(center, 8, 1.8);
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

        Location skyOrigin = skill3Center.getOrDefault(uuid, player.getLocation().add(0, 6.5, 0))
                .clone()
                .add((Math.random() - 0.5) * 3.0, -1.0, (Math.random() - 0.5) * 3.0);
        RubikFace face = RUBIK_FACES.get(new Random().nextInt(RUBIK_FACES.size()));
        BlockDisplay slamCube = spawnCube(skyOrigin, face, 1.35f);

        skyOrigin.getWorld().playSound(skyOrigin, Sound.ENTITY_WITHER_SHOOT, 0.5f, 1.5f);
        spawnRainbowBurstParticles(skyOrigin, 18, 1.0);

        new BukkitRunnable() {
            int fallTicks = 0;

            @Override
            public void run() {
                if (fallTicks >= 12 || !slamCube.isValid()) {
                    Location impact = slamCube.getLocation();
                    if (impact.getWorld() != null) {
                        impact.getWorld().playSound(impact, Sound.BLOCK_ANVIL_LAND, 0.65f, 1.4f);
                        spawnRainbowBurstParticles(impact, 28, 1.8);
                        for (LivingEntity entity : impact.getNearbyLivingEntities(5.5)) {
                            if (!entity.equals(player)) {
                                double dmg = 10.0;
                                entity.damage(dmg, player);
                                spawnDamagePopup(entity.getLocation(), dmg);
                            }
                        }
                    }
                    slamCube.remove();
                    cancel();
                    return;
                }
                slamCube.teleport(slamCube.getLocation().add(0, -0.55, 0));
                float a = fallTicks * 0.4f;
                Quaternionf rot = new Quaternionf().rotationXYZ(a, a, 0f);
                Transformation t = slamCube.getTransformation();
                slamCube.setTransformation(new Transformation(t.getTranslation(), rot, t.getScale(), new Quaternionf()));
                fallTicks++;
            }
        }.runTaskTimer(this, 0L, 1L);
    }
}
