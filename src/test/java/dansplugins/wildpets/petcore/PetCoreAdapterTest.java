package dansplugins.wildpets.petcore;

import dansplugins.wildpets.pet.Pet;
import org.junit.Before;
import org.junit.Test;
import preponderous.petcore.Access;
import preponderous.petcore.PetRecord;
import preponderous.petcore.Taming;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.atLeast;

public class PetCoreAdapterTest {
    private final UUID petId = UUID.randomUUID();
    private final UUID owner = UUID.randomUUID();
    private final UUID friend = UUID.randomUUID();
    private final UUID stranger = UUID.randomUUID();
    private Pet pet;
    private List<UUID> accessList;

    @Before
    public void setUp() {
        pet = mock(Pet.class);
        accessList = new ArrayList<>(Arrays.asList(owner, friend));
        when(pet.getUniqueID()).thenReturn(petId);
        when(pet.getOwnerUUID()).thenReturn(owner);
        when(pet.getName()).thenReturn("Rex");
        when(pet.getAccessList()).thenReturn(accessList);
    }

    @Test
    public void recordLeavesTheOwnerOutOfTrusted() {
        PetRecord record = PetCoreAdapter.toRecord(pet);
        assertEquals(petId.toString(), record.id);
        assertEquals(owner.toString(), record.owner);
        assertEquals("Rex", record.name);
        assertEquals(Arrays.asList(friend.toString()), record.trusted);
    }

    @Test
    public void unlockedPetsAreOpenToEveryone() {
        when(pet.isLocked()).thenReturn(false);
        assertTrue(PetCoreAdapter.canInteract(pet, stranger));
    }

    @Test
    public void lockedPetsAreOpenToOwnerAndAccessListOnly() {
        when(pet.isLocked()).thenReturn(true);
        assertTrue(PetCoreAdapter.canInteract(pet, owner));
        assertTrue(PetCoreAdapter.canInteract(pet, friend));
        assertFalse(PetCoreAdapter.canInteract(pet, stranger));
    }

    @Test
    public void ownerWithoutAnAccessListEntryStillHasAccess() {
        accessList.clear();
        when(pet.isLocked()).thenReturn(true);
        assertTrue(PetCoreAdapter.canInteract(pet, owner));
    }

    @Test
    public void onlyTheOwnerMayLockUnlockOrTrade() {
        for (Access.Command command : new Access.Command[]{Access.Command.LOCK, Access.Command.UNLOCK, Access.Command.TRANSFER}) {
            assertTrue(PetCoreAdapter.canManage(pet, owner, command));
            assertFalse(PetCoreAdapter.canManage(pet, friend, command));
            assertFalse(PetCoreAdapter.canManage(pet, stranger, command));
        }
    }

    @Test
    public void tradeCheckRefusesYourselfAndLeavesThePetAlone() {
        assertEquals(Access.TransferResult.SAME_OWNER, PetCoreAdapter.checkTransfer(pet, owner, owner, 0, Integer.MAX_VALUE));
        assertEquals(Access.TransferResult.NOT_OWNER, PetCoreAdapter.checkTransfer(pet, stranger, friend, 0, Integer.MAX_VALUE));
        assertEquals(Access.TransferResult.OK, PetCoreAdapter.checkTransfer(pet, owner, friend, 0, Integer.MAX_VALUE));
        // The check only reads the pet; Wild Pets' transferPet does the move.
        verify(pet, atLeast(1)).getUniqueID();
        verify(pet, atLeast(1)).getOwnerUUID();
        verify(pet, atLeast(1)).getName();
        verify(pet, atLeast(1)).isLocked();
        verify(pet, atLeast(1)).getAccessList();
        verifyNoMoreInteractions(pet);
    }

    @Test
    public void rollMatchesTheChance() {
        assertTrue(PetCoreAdapter.rollSucceeds(0.25, 0.0));
        assertTrue(PetCoreAdapter.rollSucceeds(0.25, 0.2499));
        assertFalse(PetCoreAdapter.rollSucceeds(0.25, 0.25));
        assertFalse(PetCoreAdapter.rollSucceeds(0.0, 0.0));
        assertTrue(PetCoreAdapter.rollSucceeds(1.0, 0.9999));
        assertFalse(PetCoreAdapter.rollSucceeds(Double.NaN, 0.1));
    }

    @Test
    public void rollKeepsTheOldOdds() {
        // Old rule: tamed when random > 1 - chance. Over an even grid of rolls both rules
        // tame the same share of attempts.
        double[] chances = {0.0, 0.1, 0.25, 0.5, 0.75, 0.9, 1.0};
        int steps = 10000;
        for (double chance : chances) {
            int oldTamed = 0;
            int newTamed = 0;
            for (int i = 0; i < steps; i++) {
                double roll = (i + 0.5) / steps;
                if (roll > 1 - chance) oldTamed++;
                if (PetCoreAdapter.rollSucceeds(chance, roll)) newTamed++;
            }
            assertEquals("chance " + chance, oldTamed, newTamed, 1);
        }
    }

    @Test
    public void tamingGateKeepsWildPetsOrderMessagesAndSessions() {
        Taming.Request q = new Taming.Request();
        q.tameable = false;
        q.alreadyPet = true;
        assertEquals(Taming.Check.NOT_TAMEABLE, Taming.check(q));
        q.tameable = true;
        assertEquals(Taming.Check.ALREADY_PET, Taming.check(q));
        q.alreadyPet = false;
        q.enabled = false;
        assertEquals(Taming.Check.DISABLED, Taming.check(q));
        q.enabled = true;
        q.petCount = 3;
        q.petLimit = 3;
        assertEquals(Taming.Check.AT_LIMIT, Taming.check(q));
        q.petLimit = 4;
        q.itemsRequired = 2;
        q.itemsHeld = 1;
        assertEquals(Taming.Check.MISSING_ITEMS, Taming.check(q));
        q.itemsHeld = 2;
        assertEquals(Taming.Check.OK, Taming.check(q));

        assertEquals("You can only tame living entities.", PetCoreAdapter.tamingRefusal(Taming.Check.NOT_TAMEABLE, 0, null));
        assertEquals("That entity is already a pet.", PetCoreAdapter.tamingRefusal(Taming.Check.ALREADY_PET, 0, null));
        assertEquals("Taming has been disabled for this entity.", PetCoreAdapter.tamingRefusal(Taming.Check.DISABLED, 0, null));
        assertEquals("You have reached your pet limit.", PetCoreAdapter.tamingRefusal(Taming.Check.AT_LIMIT, 0, null));
        assertEquals("You need to use 2 wheat to tame this entity.", PetCoreAdapter.tamingRefusal(Taming.Check.MISSING_ITEMS, 2, Material.WHEAT));

        // Wild Pets kept taming mode only when taming was disabled for the entity.
        assertTrue(Taming.endsSession(Taming.Check.NOT_TAMEABLE));
        assertTrue(Taming.endsSession(Taming.Check.ALREADY_PET));
        assertFalse(Taming.endsSession(Taming.Check.DISABLED));
        assertTrue(Taming.endsSession(Taming.Check.AT_LIMIT));
        assertTrue(Taming.endsSession(Taming.Check.MISSING_ITEMS));
    }

    @Test
    public void tamingOutcomeEndsTheSessionLikeBefore() {
        assertTrue(Taming.attempt(1.0, 0.5, false).endSession);
        assertFalse(Taming.attempt(0.0, 0.5, false).endSession);
        assertTrue(Taming.attempt(0.0, 0.5, true).endSession);
    }
}
