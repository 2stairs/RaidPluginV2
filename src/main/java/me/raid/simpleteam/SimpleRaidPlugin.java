package me.raid.simpleteam;

import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class SimpleRaidPlugin extends JavaPlugin implements CommandExecutor, Listener {

    private static final long UNTEAM_GRACE_MILLIS = 10_000L;
    private static final long TPA_COOLDOWN_MILLIS = 60_000L;
    private static final long TPA_EXPIRE_MILLIS = 60_000L;

    private final Map<UUID, String> playerTeams = new HashMap<>();
    private final Map<String, Long> friendlyFireGraceUntil = new HashMap<>();
    private final Map<UUID, Long> tpaCooldownUntil = new HashMap<>();
    private final Map<UUID, TpaRequest> pendingRequests = new HashMap<>();

    private static class TpaRequest {
        final UUID requesterId;
        final long expiresAt;

        TpaRequest(UUID requesterId, long expiresAt) {
            this.requesterId = requesterId;
            this.expiresAt = expiresAt;
        }
    }

    @Override
    public void onEnable() {
        getCommand("team").setExecutor(this);
        getCommand("unteam").setExecutor(this);
        getCommand("top").setExecutor(this);
        getCommand("tpa").setExecutor(this);
        getCommand("tpaaccept").setExecutor(this);
        getCommand("tpadeny").setExecutor(this);
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("RaidPluginV2 활성화 완료");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String cmd = command.getName().toLowerCase();

        if (cmd.equals("team")) {
            return handleTeam(sender, args);
        }
        if (cmd.equals("unteam")) {
            return handleUnteam(sender, args);
        }
        if (cmd.equals("top")) {
            return handleTop(sender);
        }
        if (cmd.equals("tpa")) {
            return handleTpa(sender, args);
        }
        if (cmd.equals("tpaaccept")) {
            return handleTpaResponse(sender, args, true);
        }
        if (cmd.equals("tpadeny")) {
            return handleTpaResponse(sender, args, false);
        }
        return false;
    }

    private boolean handleTeam(CommandSender sender, String[] args) {
        if (args.length != 1 || !args[0].contains(",")) {
            sender.sendMessage(ChatColor.RED + "사용법: /team (플레이어1),(플레이어2)");
            return true;
        }
        String[] names = args[0].split(",");
        if (names.length != 2) {
            sender.sendMessage(ChatColor.RED + "두 명의 플레이어 이름을 쉼표(,)로 구분해 입력해주세요.");
            return true;
        }

        Player p1 = Bukkit.getPlayerExact(names[0].trim());
        Player p2 = Bukkit.getPlayerExact(names[1].trim());
        if (p1 == null || p2 == null) {
            sender.sendMessage(ChatColor.RED + "두 플레이어 모두 접속 중이어야 합니다.");
            return true;
        }
        if (p1.equals(p2)) {
            sender.sendMessage(ChatColor.RED + "자기 자신과 팀을 맺을 수 없습니다.");
            return true;
        }

        createOrJoinTeam(p1, p2);
        friendlyFireGraceUntil.remove(pairKey(p1.getUniqueId(), p2.getUniqueId()));
        Bukkit.broadcastMessage(ChatColor.GREEN + "[팀] " + ChatColor.WHITE + p1.getName() + "님과 " + p2.getName() + "님이 팀이 되었습니다!");
        return true;
    }

    private boolean handleUnteam(CommandSender sender, String[] args) {
        if (args.length != 1 || !args[0].contains(",")) {
            sender.sendMessage(ChatColor.RED + "사용법: /unteam (플레이어1),(플레이어2)");
            return true;
        }
        String[] names = args[0].split(",");
        if (names.length != 2) {
            sender.sendMessage(ChatColor.RED + "두 명의 플레이어 이름을 쉼표(,)로 구분해 입력해주세요.");
            return true;
        }

        Player p1 = Bukkit.getPlayerExact(names[0].trim());
        Player p2 = Bukkit.getPlayerExact(names[1].trim());
        if (p1 == null || p2 == null) {
            sender.sendMessage(ChatColor.RED + "두 플레이어 모두 접속 중이어야 합니다.");
            return true;
        }

        String t1 = playerTeams.get(p1.getUniqueId());
        String t2 = playerTeams.get(p2.getUniqueId());
        if (t1 == null || !t1.equals(t2)) {
            sender.sendMessage(ChatColor.RED + "두 플레이어는 같은 팀이 아닙니다.");
            return true;
        }

        removeTeamMember(p1);
        removeTeamMember(p2);
        friendlyFireGraceUntil.put(pairKey(p1.getUniqueId(), p2.getUniqueId()), System.currentTimeMillis() + UNTEAM_GRACE_MILLIS);
        Bukkit.broadcastMessage(ChatColor.YELLOW + "[팀] " + ChatColor.WHITE + p1.getName() + "님과 " + p2.getName() + "님의 팀이 해체되었습니다. (10초간 서로 공격 불가)");
        return true;
    }

    private boolean handleTop(CommandSender sender) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("플레이어만 사용할 수 있습니다.");
            return true;
        }
        Player player = (Player) sender;
        World world = player.getWorld();
        if (world.getEnvironment() == World.Environment.NETHER) {
            player.sendMessage(ChatColor.RED + "네더에서는 /top을 사용할 수 없습니다.");
            return true;
        }
        Location loc = player.getLocation();
        int highestY = world.getHighestBlockYAt(loc);
        Location topLoc = new Location(world, loc.getX(), highestY + 1.0, loc.getZ(), loc.getYaw(), loc.getPitch());
        player.teleport(topLoc);
        player.sendMessage(ChatColor.AQUA + "지상으로 이동했습니다!");
        return true;
    }

    private boolean handleTpa(CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("플레이어만 사용할 수 있습니다.");
            return true;
        }
        if (args.length != 1) {
            sender.sendMessage(ChatColor.RED + "사용법: /tpa (플레이어)");
            return true;
        }

        Player requester = (Player) sender;
        long now = System.currentTimeMillis();
        long cooldownEnd = tpaCooldownUntil.getOrDefault(requester.getUniqueId(), 0L);
        if (now < cooldownEnd) {
            long remainSec = (cooldownEnd - now + 999L) / 1000L;
            requester.sendMessage(ChatColor.RED + "TPA 쿨타임이 " + remainSec + "초 남았습니다.");
            return true;
        }

        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null) {
            requester.sendMessage(ChatColor.RED + "해당 플레이어가 접속 중이지 않습니다.");
            return true;
        }
        if (target.equals(requester)) {
            requester.sendMessage(ChatColor.RED + "자기 자신에게는 /tpa를 보낼 수 없습니다.");
            return true;
        }

        pendingRequests.put(target.getUniqueId(), new TpaRequest(requester.getUniqueId(), now + TPA_EXPIRE_MILLIS));
        tpaCooldownUntil.put(requester.getUniqueId(), now + TPA_COOLDOWN_MILLIS);

        requester.sendMessage(ChatColor.GREEN + target.getName() + "님에게 TPA 요청을 보냈습니다. (쿨타임 1분)");

        TextComponent header = new TextComponent(ChatColor.AQUA + "[TPA] " + ChatColor.WHITE + requester.getName() + "님이 이동 요청을 보냈습니다. ");
        TextComponent acceptBtn = new TextComponent(ChatColor.GREEN + "[수락하기]");
        acceptBtn.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/tpaaccept " + requester.getName()));

        TextComponent space = new TextComponent(" ");

        TextComponent denyBtn = new TextComponent(ChatColor.RED + "[거절하기]");
        denyBtn.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/tpadeny " + requester.getName()));

        header.addExtra(acceptBtn);
        header.addExtra(space);
        header.addExtra(denyBtn);
        target.spigot().sendMessage(header);
        return true;
    }

    private boolean handleTpaResponse(CommandSender sender, String[] args, boolean accept) {
        if (!(sender instanceof Player)) {
            return true;
        }
        Player target = (Player) sender;
        TpaRequest req = pendingRequests.get(target.getUniqueId());
        long now = System.currentTimeMillis();

        if (req == null || now > req.expiresAt) {
            pendingRequests.remove(target.getUniqueId());
            target.sendMessage(ChatColor.RED + "유효한 TPA 요청이 없습니다.");
            return true;
        }

        Player requester = Bukkit.getPlayer(req.requesterId);
        if (requester == null || !requester.isOnline()) {
            pendingRequests.remove(target.getUniqueId());
            target.sendMessage(ChatColor.RED + "요청자가 오프라인입니다.");
            return true;
        }

        if (args.length == 1 && !requester.getName().equalsIgnoreCase(args[0])) {
            target.sendMessage(ChatColor.RED + "요청자 이름이 일치하지 않습니다.");
            return true;
        }

        pendingRequests.remove(target.getUniqueId());

        if (!accept) {
            target.sendMessage(ChatColor.YELLOW + requester.getName() + "님의 TPA 요청을 거절했습니다.");
            requester.sendMessage(ChatColor.RED + target.getName() + "님이 TPA 요청을 거절했습니다.");
            return true;
        }

        target.sendMessage(ChatColor.GREEN + requester.getName() + "님의 TPA 요청을 수락했습니다. 5초 대기 중...");
        requester.sendMessage(ChatColor.GREEN + target.getName() + "님이 수락했습니다! 5초 동안 움직이지 마세요.");

        final Location startLoc = requester.getLocation().clone();
        new BukkitRunnable() {
            int ticksElapsed = 0;

            @Override
            public void run() {
                if (!requester.isOnline() || !target.isOnline()) {
                    cancel();
                    return;
                }
                Location current = requester.getLocation();
                if (!current.getWorld().equals(startLoc.getWorld()) || current.distanceSquared(startLoc) > 0.04) {
                    requester.sendMessage(ChatColor.RED + "움직여서 TPA가 취소되었습니다!");
                    target.sendMessage(ChatColor.YELLOW + requester.getName() + "님이 움직여 TPA가 취소되었습니다.");
                    cancel();
                    return;
                }

                ticksElapsed += 5;
                if (ticksElapsed >= 100) {
                    requester.teleport(target.getLocation());
                    requester.sendMessage(ChatColor.AQUA + target.getName() + "님에게 이동했습니다!");
                    target.sendMessage(ChatColor.AQUA + requester.getName() + "님이 이동해 왔습니다.");
                    cancel();
                }
            }
        }.runTaskTimer(this, 5L, 5L);

        return true;
    }

    private void createOrJoinTeam(Player p1, Player p2) {
        Scoreboard board = Bukkit.getScoreboardManager().getMainScoreboard();
        String existingTeam = playerTeams.get(p1.getUniqueId());
        if (existingTeam == null) {
            existingTeam = playerTeams.get(p2.getUniqueId());
        }

        String teamName = (existingTeam != null) ? existingTeam : "raid_" + p1.getName();
        if (teamName.length() > 16) {
            teamName = teamName.substring(0, 16);
        }

        Team sbTeam = board.getTeam(teamName);
        if (sbTeam == null) {
            sbTeam = board.registerNewTeam(teamName);
            sbTeam.setColor(ChatColor.GREEN);
            sbTeam.setAllowFriendlyFire(false);
        }

        if (playerTeams.containsKey(p1.getUniqueId()) && !playerTeams.get(p1.getUniqueId()).equals(teamName)) {
            removeTeamMember(p1);
        }
        if (playerTeams.containsKey(p2.getUniqueId()) && !playerTeams.get(p2.getUniqueId()).equals(teamName)) {
            removeTeamMember(p2);
        }

        sbTeam.addEntry(p1.getName());
        sbTeam.addEntry(p2.getName());
        playerTeams.put(p1.getUniqueId(), teamName);
        playerTeams.put(p2.getUniqueId(), teamName);
    }

    private void removeTeamMember(Player player) {
        String teamName = playerTeams.remove(player.getUniqueId());
        if (teamName == null) return;

        Scoreboard board = Bukkit.getScoreboardManager().getMainScoreboard();
        Team sbTeam = board.getTeam(teamName);
        if (sbTeam != null) {
            sbTeam.removeEntry(player.getName());
            if (sbTeam.getEntries().isEmpty()) {
                sbTeam.unregister();
            }
        }
    }

    private String pairKey(UUID a, UUID b) {
        return (a.compareTo(b) < 0) ? a + ":" + b : b + ":" + a;
    }

    @EventHandler
    public void onTeamDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player)) return;
        Player victim = (Player) event.getEntity();
        Player attacker = null;

        if (event.getDamager() instanceof Player) {
            attacker = (Player) event.getDamager();
        } else if (event.getDamager() instanceof Projectile) {
            Projectile proj = (Projectile) event.getDamager();
            if (proj.getShooter() instanceof Player) {
                attacker = (Player) proj.getShooter();
            }
        }

        if (attacker == null || attacker.equals(victim)) return;

        String t1 = playerTeams.get(attacker.getUniqueId());
        String t2 = playerTeams.get(victim.getUniqueId());
        if (t1 != null && t1.equals(t2)) {
            event.setCancelled(true);
            return;
        }

        String key = pairKey(attacker.getUniqueId(), victim.getUniqueId());
        Long graceUntil = friendlyFireGraceUntil.get(key);
        if (graceUntil != null) {
            if (System.currentTimeMillis() < graceUntil) {
                event.setCancelled(true);
            } else {
                friendlyFireGraceUntil.remove(key);
            }
        }
    }
}
