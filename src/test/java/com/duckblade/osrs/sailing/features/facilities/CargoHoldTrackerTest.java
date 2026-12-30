package com.duckblade.osrs.sailing.features.facilities;

import com.google.common.collect.HashMultiset;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Multiset;
import java.util.Map;
import org.junit.Assert;
import org.junit.Test;

public class CargoHoldTrackerTest
{

	private static final int UNKNOWN = -1;
	private static final int SALVAGE = 32855;

	// recorded in game with three boats owned
	@Test
	public void findsChosenBoat()
	{
		// last boarded boat 3
		Assert.assertEquals(0, chosenBoatSlot(15, 2, "1 - Salty Walrus", "2 - Swift Gull"));
		Assert.assertEquals(1, chosenBoatSlot(32, 2, "1 - Salty Walrus", "2 - Swift Gull"));

		// last boarded boat 2, so the second in the list is boat 3
		Assert.assertEquals(0, chosenBoatSlot(15, 1, "1 - Salty Walrus", "2 - Quiet Otter"));
		Assert.assertEquals(2, chosenBoatSlot(32, 1, "1 - Salty Walrus", "2 - Quiet Otter"));
	}

	@Test
	public void lastBoardedBoatHasNoNumber()
	{
		Map<Integer, String> recent = ImmutableMap.of(0, "Recent Boat", 4, "Quiet Otter", 14, "Collect From");
		int position = CargoHoldTracker.chosenBoatPosition(14, recent::get);
		Assert.assertEquals(-1, CargoHoldTracker.otherBoatSlot(position, 2, slot -> slot < 3));
	}

	@Test
	public void skipsUnownedBoats()
	{
		Assert.assertEquals(3, CargoHoldTracker.otherBoatSlot(2, 0, slot -> slot != 2));
		Assert.assertEquals(-1, CargoHoldTracker.otherBoatSlot(3, 0, slot -> slot < 3));
	}

	@Test
	public void recognisesFullMessages()
	{
		Assert.assertTrue(CargoHoldTracker.isCargoHoldFullMessage("Your crewmate on the salvaging hook cannot salvage as the cargo hold is full."));
		Assert.assertTrue(CargoHoldTracker.isCargoHoldFullMessage("The cargo hold is full. It has a max capacity of 160."));
		Assert.assertFalse(CargoHoldTracker.isCargoHoldFullMessage("Your inventory is too full to hold any more plundered salvage."));
	}

	@Test
	public void fillStaysFullWhenRepeated()
	{
		Multiset<Integer> hold = HashMultiset.create();
		hold.add(SALVAGE, 151);

		Assert.assertTrue(CargoHoldTracker.fill(hold, 160));
		Assert.assertEquals(160, hold.size());
		Assert.assertFalse(CargoHoldTracker.fill(hold, 160));
		Assert.assertEquals(160, hold.size());
		Assert.assertEquals(9, hold.count(UNKNOWN));
	}

	@Test
	public void fillNeedsKnownCapacity()
	{
		Multiset<Integer> hold = HashMultiset.create();
		Assert.assertFalse(CargoHoldTracker.fill(hold, -1));
		Assert.assertTrue(hold.isEmpty());
	}

	@Test
	public void depositReplacesUnknownItems()
	{
		Multiset<Integer> hold = HashMultiset.create();
		hold.add(SALVAGE, 151);
		CargoHoldTracker.fill(hold, 160);
		hold.add(SALVAGE, 4);

		CargoHoldTracker.dropExcessUnknown(hold, 160);
		Assert.assertEquals(160, hold.size());
		Assert.assertEquals(5, hold.count(UNKNOWN));
	}

	private static int chosenBoatSlot(int buttonIndex, int lastBoardedSlot, String first, String second)
	{
		Map<Integer, String> list = ImmutableMap.of(5, first, 15, "Collect From", 22, second, 32, "Collect From");
		return CargoHoldTracker.otherBoatSlot(
			CargoHoldTracker.chosenBoatPosition(buttonIndex, list::get),
			lastBoardedSlot,
			slot -> slot < 3
		);
	}

}
