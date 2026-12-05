package dansplugins.wildpets.listeners;

import dansplugins.wildpets.WildPets;
import dansplugins.wildpets.data.EphemeralData;
import dansplugins.wildpets.info.InfoSender;
import dansplugins.wildpets.pet.list.PetListRepository;
import dansplugins.wildpets.pet.Pet;
import dansplugins.wildpets.config.ConfigService;
import dansplugins.wildpets.config.EntityConfig;
import dansplugins.wildpets.config.EntityConfigService;
import dansplugins.wildpets.pet.record.PetRecordRepository;
import dansplugins.wildpets.petcore.PetCoreAdapter;
import dansplugins.wildpets.scheduler.Scheduler;
import dansplugins.wildpets.helpers.ServerProvider;
import dansplugins.wildpets.helpers.UUIDChecker;
import dansplugins.wildpets.utils.MessageFormat;

import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.spigotmc.event.entity.EntityMountEvent;
import preponderous.petcore.Access;
import preponderous.petcore.Taming;

import java.util.Random;
import java.util.UUID;

/**
 * @author Daniel McCoy Stephenson
 */
public class InteractionHandler implements Listener {
    private final EntityConfigService entityConfigService;
    private final PetListRepository petListRepository;
    private final PetRecordRepository petRecordRepository;
    private final EphemeralData ephemeralData;
    private final WildPets wildPets;
    private final ConfigService configService;
    private final Scheduler scheduler;
    private final ServerProvider serverProvider;

    public InteractionHandler(EntityConfigService entityConfigService, PetListRepository petListRepository, PetRecordRepository petRecordRepository, EphemeralData ephemeralData, WildPets wildPets, ConfigService configService, Scheduler scheduler) {
        this(entityConfigService, petListRepository, petRecordRepository, ephemeralData, wildPets, configService, scheduler, new ServerProvider());
    }

    public InteractionHandler(EntityConfigService entityConfigService, PetListRepository petListRepository, PetRecordRepository petRecordRepository, EphemeralData ephemeralData, WildPets wildPets, ConfigService configService, Scheduler scheduler, ServerProvider serverProvider) {
        this.entityConfigService = entityConfigService;
        this.petListRepository = petListRepository;
        this.petRecordRepository = petRecordRepository;
        this.ephemeralData = ephemeralData;
        this.wildPets = wildPets;
        this.configService = configService;
        this.scheduler = scheduler;
        this.serverProvider = serverProvider;
    }

    @EventHandler()
    public void handle(PlayerInteractEntityEvent event) {
        Entity clickedEntity = event.getRightClicked();
        
        Player player = event.getPlayer();
        
        Pet pet = petListRepository.getPet(clickedEntity);

        // Mode handlers may return early when they refuse an action; the access
        // check below must still run so a locked pet's interaction is blocked.
        handlePlayerMode(event, player, clickedEntity, pet);

        if (pet == null) {
            return;
        }

        if (!PetCoreAdapter.canInteract(pet, player.getUniqueId())) {
            player.sendMessage(ChatColor.RED + "You don't have access to this pet.");
            event.setCancelled(true);
        }
    }

    private void handlePlayerMode(PlayerInteractEntityEvent event, Player player, Entity clickedEntity, Pet pet) {
        if (ephemeralData.isPlayerTaming(player.getUniqueId())) {
            setRightClickCooldown(player, 1);

            if (clickedEntity instanceof Player) {
                player.sendMessage(ChatColor.RED + "You can't tame players.");
                return;
            }

            // pet-core runs the taming gate in Wild Pets' order: not tameable, already a pet,
            // disabled, pet limit, items. Players are refused above without ending the session.
            Taming.Request request = new Taming.Request();
            request.tameable = clickedEntity instanceof LivingEntity;
            request.alreadyPet = pet != null;
            Material requiredMaterial = null;
            int requiredAmount = 0;
            ItemStack itemStack = null;
            if (request.tameable && !request.alreadyPet) {
                itemStack = player.getInventory().getItemInMainHand();
                EntityConfig entityConfig = entityConfigService.acquireConfiguration(clickedEntity);
                if (wildPets.isDebugEnabled() && entityConfig.getType().equalsIgnoreCase("default")) {
                    player.sendMessage(ChatColor.BLUE + "[DEBUG] This entity doesn't have a configuration.");
                }
                request.enabled = entityConfig.isEnabled();
                request.petCount = petListRepository.getPetList(player.getUniqueId()).getNumPets();
                request.petLimit = configService.getInt("petLimit");
                requiredMaterial = entityConfig.getRequiredTamingItem();
                requiredAmount = entityConfig.getTamingItemAmount();
                request.itemsRequired = requiredAmount;
                request.itemsHeld = itemStack.getType() == requiredMaterial ? itemStack.getAmount() : 0;
                if (wildPets.isDebugEnabled() && request.enabled) {
                    System.out.println("[DEBUG] Number of pets: " + request.petCount);
                    System.out.println("[DEBUG] Pet Limit: " + request.petLimit);
                }
            }

            Taming.Check check = Taming.check(request);
            if (check != Taming.Check.OK) {
                player.sendMessage(ChatColor.RED + PetCoreAdapter.tamingRefusal(check, requiredAmount, requiredMaterial));
                if (Taming.endsSession(check)) {
                    ephemeralData.setPlayerAsNotTaming(player.getUniqueId());
                }
                return;
            }

            // handle chance to tame
            if (!rollDice(entityConfigService.acquireConfiguration(clickedEntity).getChanceToSucceed())) {
                player.sendMessage(ChatColor.RED + "Taming failed.");
                if (configService.getBoolean("cancelTamingAfterFailedAttempt")) {
                    ephemeralData.setPlayerAsNotTaming(player.getUniqueId());
                }
                if (itemStack.getAmount() > requiredAmount) {
                    player.getInventory().setItemInMainHand(new ItemStack(itemStack.getType(), itemStack.getAmount() - requiredAmount));
                }
                else {
                    player.getInventory().setItemInMainHand(new ItemStack(Material.AIR));
                }
                return;
            }

            petListRepository.addNewPet(player, clickedEntity);
            player.sendMessage("");
            player.sendMessage(MessageFormat.header("Wild Pets", "Tame"));
            player.sendMessage(MessageFormat.line(ChatColor.GREEN + "Tamed."));
            player.sendMessage(MessageFormat.footer());
            ephemeralData.setPlayerAsNotTaming(player.getUniqueId());

            if (itemStack.getAmount() > requiredAmount) {
                player.getInventory().setItemInMainHand(new ItemStack(itemStack.getType(), itemStack.getAmount() - requiredAmount));
            }
            else {
                player.getInventory().setItemInMainHand(new ItemStack(Material.AIR));
            }

            ephemeralData.selectPetForPlayer(petListRepository.getPet(clickedEntity), player.getUniqueId());
        }
        else if (ephemeralData.isPlayerSelecting(player.getUniqueId())) {
            setRightClickCooldown(player, 1);

            if (pet == null) {
                player.sendMessage(ChatColor.RED + "That entity is not a pet.");
                ephemeralData.setPlayerAsNotSelecting(player.getUniqueId());
                return;
            }

            if (petListRepository.getPlayersPet(player, clickedEntity) == null) {
                player.sendMessage(ChatColor.RED + "That entity is not your pet.");
                ephemeralData.setPlayerAsNotSelecting(player.getUniqueId());
                return;
            }

            ephemeralData.selectPetForPlayer(pet, player.getUniqueId());
            player.sendMessage("");
            player.sendMessage(MessageFormat.header("Wild Pets", "Select"));
            player.sendMessage(MessageFormat.line(ChatColor.GREEN + pet.getName() + " selected."));
            player.sendMessage(MessageFormat.footer());
            ephemeralData.setPlayerAsNotSelecting(player.getUniqueId());
        }
        else if (ephemeralData.isPlayerLocking(player.getUniqueId())) {

            if (pet == null) {
                player.sendMessage(ChatColor.RED + "This entity isn't a pet.");
                ephemeralData.setPlayerAsNotLocking(player.getUniqueId());
                return;
            }

            if (!PetCoreAdapter.canManage(pet, player.getUniqueId(), Access.Command.LOCK)) {
                player.sendMessage(ChatColor.RED + "This is not your pet.");
                ephemeralData.setPlayerAsNotLocking(player.getUniqueId());
                return;
            }

            boolean locked = pet.isLocked();
            if (locked) {
                player.sendMessage(ChatColor.RED + "This pet is already locked.");
                ephemeralData.setPlayerAsNotLocking(player.getUniqueId());
                return;
            }
            pet.setLocked(true);
            player.sendMessage("");
            player.sendMessage(MessageFormat.header("Wild Pets", "Lock"));
            player.sendMessage(MessageFormat.line(ChatColor.GREEN + "This pet has been locked."));
            player.sendMessage(MessageFormat.footer());
            ephemeralData.setPlayerAsNotLocking(player.getUniqueId());
            event.setCancelled(true);
        }
        else if (ephemeralData.isPlayerUnlocking(player.getUniqueId())) {

            if (pet == null) {
                player.sendMessage(ChatColor.RED + "This entity isn't a pet.");
                ephemeralData.setPlayerAsNotUnlocking(player.getUniqueId());
                return;
            }

            if (!PetCoreAdapter.canManage(pet, player.getUniqueId(), Access.Command.UNLOCK)) {
                player.sendMessage(ChatColor.RED + "This is not your pet.");
                ephemeralData.setPlayerAsNotUnlocking(player.getUniqueId());
                return;
            }

            boolean locked = pet.isLocked();
            if (!locked) {
                player.sendMessage(ChatColor.RED + "This pet is already unlocked.");
                ephemeralData.setPlayerAsNotUnlocking(player.getUniqueId());
                return;
            }
            pet.setLocked(false);
            player.sendMessage("");
            player.sendMessage(MessageFormat.header("Wild Pets", "Unlock"));
            player.sendMessage(MessageFormat.line(ChatColor.GREEN + "This pet has been unlocked."));
            player.sendMessage(MessageFormat.footer());
            ephemeralData.setPlayerAsNotUnlocking(player.getUniqueId());
            event.setCancelled(true);
        }
        else if (ephemeralData.isPlayerCheckingAccess(player.getUniqueId())) {

            if (pet == null) {
                player.sendMessage(ChatColor.RED + "This entity isn't a pet.");
                ephemeralData.setPlayerAsNotCheckingAccess(player.getUniqueId());
                ephemeralData.setPlayerAsNotCheckingAccess(player.getUniqueId());
                return;
            }

            boolean locked = pet.isLocked();
            if (!locked) {
                player.sendMessage(ChatColor.RED + "This pet isn't locked.");
                ephemeralData.setPlayerAsNotCheckingAccess(player.getUniqueId());
                return;
            }

            if (pet.getAccessList().size() == 0) {
                player.sendMessage(ChatColor.RED + "No one has access to this pet.");
                ephemeralData.setPlayerAsNotCheckingAccess(player.getUniqueId());
                return;
            }

            if (pet.getAccessList().size() == 1 && pet.getAccessList().get(0).equals(player.getUniqueId())) {
                player.sendMessage(ChatColor.RED + "No one has access to this pet but you.");
                ephemeralData.setPlayerAsNotCheckingAccess(player.getUniqueId());
                return;
            }

            player.sendMessage("");
            player.sendMessage(MessageFormat.header("Wild Pets", "Access List"));

            UUIDChecker uuidChecker = new UUIDChecker(serverProvider);

            for (UUID uuid : pet.getAccessList()) {
                String playerName = uuidChecker.findPlayerNameBasedOnUUID(uuid);
                if (playerName != null) {
                    player.sendMessage(MessageFormat.line(ChatColor.WHITE + playerName));
                }
            }
            player.sendMessage(MessageFormat.footer());
            ephemeralData.setPlayerAsNotCheckingAccess(player.getUniqueId());
            event.setCancelled(true);
        }
        else if (ephemeralData.isPlayerGrantingAccess(player.getUniqueId())) {
            // TODO: implement
        }
        else if (ephemeralData.isPlayerRevokingAccess(player.getUniqueId())) {
            // TODO: implement
        }
        else {

            if (!ephemeralData.hasRightClickCooldown(player.getUniqueId())) {
                if (pet == null) {
                    return;
                }

                setRightClickCooldown(player, configService.getInt("rightClickViewCooldown"));

                InfoSender infoSender = new InfoSender(configService, petRecordRepository, serverProvider);
                infoSender.sendInfoToPlayer(player, pet);

                if (configService.getBoolean("rightClickToSelect")) {

                    if (!pet.getOwnerUUID().equals(player.getUniqueId())) {
                        return;
                    }

                    Pet petSelection = ephemeralData.getPetSelectionForPlayer(player.getUniqueId());
                    if (petSelection == null || !petSelection.getUniqueID().equals(pet.getUniqueID())) {
                        ephemeralData.selectPetForPlayer(pet, player.getUniqueId());
                        player.sendMessage("");
                        player.sendMessage(MessageFormat.header("Wild Pets", "Select"));
                        player.sendMessage(MessageFormat.line(ChatColor.GREEN + pet.getName() + " selected."));
                        player.sendMessage(MessageFormat.footer());
                    }

                }
            }

        }
    }

    @EventHandler()
    public void handle(EntityMountEvent event) {
        Entity entity = event.getEntity();
        if (!(entity instanceof Player)) {
            return;
        }
        Player player = (Player) entity;

        Entity mount = event.getMount();
        Pet pet = petListRepository.getPet(mount);
        if (pet == null) {
            return;
        }

        if (!pet.isLocked()) {
            return;
        }

        if (!PetCoreAdapter.canInteract(pet, player.getUniqueId())) {
            event.setCancelled(true);
            player.sendMessage(ChatColor.RED + "You don't have access to this pet.");
            return;
        }

        player.sendMessage("");
        player.sendMessage(MessageFormat.header("Wild Pets", "Mount"));
        player.sendMessage(MessageFormat.line(ChatColor.GREEN + "You mount " + pet.getName()));
        player.sendMessage(MessageFormat.footer());
    }

    private void setRightClickCooldown(Player player, int seconds) {
        ephemeralData.setRightClickCooldown(player.getUniqueId(), true);
        scheduler.scheduleRightClickCooldownSetter(player, seconds);
    }

    private boolean rollDice(double chanceToSucceed) {
        double roll = new Random().nextDouble();
        boolean tamed = PetCoreAdapter.rollSucceeds(chanceToSucceed, roll);
        if (wildPets.isDebugEnabled()) { System.out.println("Rolling dice! Chance to succeed: " + chanceToSucceed * 100 + "%. Rolled " + roll * 100 + ": " + (tamed ? "tamed." : "failed.")); }
        return tamed;
    }
}
