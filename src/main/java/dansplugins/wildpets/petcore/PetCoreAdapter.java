package dansplugins.wildpets.petcore;

import dansplugins.wildpets.pet.Pet;
import org.bukkit.Material;
import preponderous.petcore.Access;
import preponderous.petcore.PetRecord;
import preponderous.petcore.Taming;

import java.util.UUID;

/**
 * Maps Wild Pets' pets onto pet-core's shared rules (https://github.com/Preponderous-Software/pet-core).
 * Only the checks go through pet-core; Wild Pets keeps its own data, saves and messages.
 */
public final class PetCoreAdapter {
    private PetCoreAdapter() {
    }

    /**
     * A pet-core view of a pet for access checks. Wild Pets' access list may contain the owner;
     * pet-core's trusted list never does, so the owner is left out.
     */
    public static PetRecord toRecord(Pet pet) {
        PetRecord record = new PetRecord();
        record.id = pet.getUniqueID().toString();
        record.owner = pet.getOwnerUUID().toString();
        record.name = pet.getName() == null ? "" : pet.getName();
        record.locked = pet.isLocked();
        for (UUID uuid : pet.getAccessList()) {
            String id = uuid.toString();
            if (!id.equals(record.owner) && !record.trusted.contains(id)) {
                record.trusted.add(id);
            }
        }
        return record;
    }

    /** True when the player may right-click or mount the pet: it is unlocked, theirs, or they have access. */
    public static boolean canInteract(Pet pet, UUID player) {
        return Access.authorize(Access.Command.VIEW, toRecord(pet), player.toString(), Access.Rules.DEFAULT) == Access.Result.OK;
    }

    /** True when the player owns the pet, which locking, unlocking and trading require. */
    public static boolean canManage(Pet pet, UUID player, Access.Command command) {
        return Access.authorize(command, toRecord(pet), player.toString(), Access.Rules.DEFAULT) == Access.Result.OK;
    }

    /**
     * Checks a trade without changing the pet: pet-core's transfer runs on a copy.
     * recipientCount is how many pets the recipient already has.
     */
    public static Access.TransferResult checkTransfer(Pet pet, UUID from, UUID to, int recipientCount, int recipientLimit) {
        return Access.transfer(toRecord(pet), from.toString(), to.toString(), recipientCount, recipientLimit);
    }

    /**
     * One taming roll. Wild Pets used to tame when {@code random > 1 - chance}; pet-core tames
     * when {@code roll < chance}. For a uniform roll in [0, 1) both succeed with probability
     * {@code chance}, so the odds are unchanged.
     */
    public static boolean rollSucceeds(double chanceToSucceed, double roll) {
        return Taming.succeeds(chanceToSucceed, roll);
    }

    /** Wild Pets' wording for each refusal of the taming gate (the same text as before pet-core). */
    public static String tamingRefusal(Taming.Check check, int requiredAmount, Material requiredMaterial) {
        switch (check) {
            case NOT_TAMEABLE:
                return "You can only tame living entities.";
            case ALREADY_PET:
                return "That entity is already a pet.";
            case DISABLED:
                return "Taming has been disabled for this entity.";
            case AT_LIMIT:
                return "You have reached your pet limit.";
            default:
                return "You need to use " + requiredAmount + " " + requiredMaterial.name().toLowerCase() + " to tame this entity.";
        }
    }
}
