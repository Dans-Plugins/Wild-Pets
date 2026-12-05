package dansplugins.wildpets.commands;

import dansplugins.wildpets.data.EphemeralData;
import dansplugins.wildpets.exceptions.PetRecordNotFoundException;
import dansplugins.wildpets.helpers.ServerProvider;
import dansplugins.wildpets.pet.Pet;
import dansplugins.wildpets.pet.list.PetListRepository;
import dansplugins.wildpets.pet.record.PetRecordRepository;
import dansplugins.wildpets.petcore.PetCoreAdapter;

import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import preponderous.petcore.Access;

import java.util.ArrayList;
import java.util.Arrays;

/**
 * @author Daniel McCoy Stephenson
 * Command to transfer a selected pet to another online player.
 */
public class TradeCommand extends AbstractPluginCommand {
    private final EphemeralData ephemeralData;
    private final PetListRepository petListRepository;
    private final PetRecordRepository petRecordRepository;
    private final ServerProvider serverProvider;

    public TradeCommand(EphemeralData ephemeralData, PetListRepository petListRepository, PetRecordRepository petRecordRepository) {
        this(ephemeralData, petListRepository, petRecordRepository, new ServerProvider());
    }

    public TradeCommand(EphemeralData ephemeralData, PetListRepository petListRepository, PetRecordRepository petRecordRepository, ServerProvider serverProvider) {
        super(new ArrayList<>(Arrays.asList("trade")), new ArrayList<>(Arrays.asList("wp.trade")));
        this.ephemeralData = ephemeralData;
        this.petListRepository = petListRepository;
        this.petRecordRepository = petRecordRepository;
        this.serverProvider = serverProvider;
    }

    @Override
    public boolean execute(CommandSender sender) {
        sender.sendMessage(ChatColor.RED + "Usage: /wp trade (playerName)");
        return false;
    }

    @Override
    public boolean execute(CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("Only players can use this command.");
            return false;
        }

        Player player = (Player) sender;

        if (args.length < 1) {
            return execute(sender);
        }

        Pet pet = ephemeralData.getPetSelectionForPlayer(player.getUniqueId());
        if (pet == null) {
            player.sendMessage(ChatColor.RED + "No pet selected. Use /wp select first.");
            return false;
        }

        // Defense in depth: the selection should already be scoped to the player's own
        // pets, but a trade is an irreversible ownership transfer, so re-verify explicitly
        // rather than relying solely on that invariant (mirrors the lock/unlock checks in
        // InteractionHandler).
        if (!PetCoreAdapter.canManage(pet, player.getUniqueId(), Access.Command.TRANSFER)) {
            player.sendMessage(ChatColor.RED + "You don't own that pet.");
            ephemeralData.clearPetSelectionForPlayer(player.getUniqueId());
            return false;
        }

        String targetName = args[0];
        Player targetPlayer = serverProvider.get().getPlayerExact(targetName);

        if (targetPlayer == null) {
            player.sendMessage(ChatColor.RED + "That player is not online.");
            return false;
        }

        // pet-core checks the trade on a copy of the pet. The recipient's pet limit is left to
        // transferPet below, which already enforces it with Wild Pets' petLimit.
        Access.TransferResult check = PetCoreAdapter.checkTransfer(pet, player.getUniqueId(), targetPlayer.getUniqueId(),
                0, Integer.MAX_VALUE);
        if (check == Access.TransferResult.SAME_OWNER) {
            player.sendMessage(ChatColor.RED + "You cannot trade a pet to yourself.");
            return false;
        }

        boolean success = petListRepository.transferPet(pet, targetPlayer.getUniqueId());
        if (!success) {
            player.sendMessage(ChatColor.RED + "Failed to transfer pet.");
            return false;
        }

        // Update pet record
        try {
            petRecordRepository.getOrCreatePetRecord(pet).setOwnerUUID(targetPlayer.getUniqueId());
        } catch (PetRecordNotFoundException e) {
            player.sendMessage(ChatColor.RED + "Pet record wasn't found & the plugin wasn't able to recover. Please report this problem to the community.");
            return false;
        }

        ephemeralData.clearPetSelectionForPlayer(player.getUniqueId());

        player.sendMessage(ChatColor.GREEN + pet.getName() + " has been traded to " + targetPlayer.getName() + ".");
        targetPlayer.sendMessage(ChatColor.GREEN + player.getName() + " has traded " + pet.getName() + " to you.");
        return true;
    }
}
