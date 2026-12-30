package com.duckblade.osrs.sailing.features.facilities;

import com.duckblade.osrs.sailing.SailingConfig;
import com.duckblade.osrs.sailing.features.courier.CourierTaskTracker;
import com.duckblade.osrs.sailing.features.util.BoatTracker;
import com.duckblade.osrs.sailing.features.util.SailingUtil;
import com.duckblade.osrs.sailing.model.Boat;
import com.duckblade.osrs.sailing.model.CargoHoldTier;
import com.duckblade.osrs.sailing.module.PluginLifecycleComponent;
import com.google.common.base.Joiner;
import com.google.common.base.Splitter;
import com.google.common.collect.HashMultiset;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMultiset;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Multiset;
import com.google.common.collect.Multisets;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Actor;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameObject;
import net.runelite.api.GameState;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.NPC;
import net.runelite.api.Player;
import net.runelite.api.Point;
import net.runelite.api.Skill;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.events.OverheadTextChanged;
import net.runelite.api.events.StatChanged;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.RuneScapeProfileChanged;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.OverlayUtil;
import net.runelite.client.util.ColorUtil;
import net.runelite.client.util.Text;

@Slf4j
@Singleton
public class CargoHoldTracker
	extends Overlay
	implements PluginLifecycleComponent
{

	private static final String CONFIG_PREFIX = "cargoHoldInventory_";

	private static final int UNKNOWN_ITEM = -1;
	private static final int NO_BOAT = -1;

	// todo cargo pickup and dropoff
	// these aren't necessary as of dec 4 2025 but jagex has said that is temporary (we'll see)
	private static final String MES_CARGO_PACK_PERSONAL = "You deposit some cargo into the cargo hold."; // always 1
	private static final String MES_CARGO_PACK_CREW = "Your crew pack the cargo they were holding into the cargo hold."; // todo determine amount?

	private static final String MSG_CREWMATE_SALVAGES = "Managed to hook some salvage! I'll put it in the cargo hold.";
	private static final String MSG_CREWMATE_SALVAGE_FULL = "The cargo hold is full. I can't salvage anything.";
	private static final String WIDGET_TEXT_CARGO_HOLD_EMPTY = "This cargo hold has no items to show here.";

	private static final Set<String> JENKINS_MESSAGES = ImmutableSet.of(
		"Woooo wooo.",
		"Woooo wooo wooo.",
		"Woooo wooooo woooo.",
		"Woooo wooo wooooo woooo."
	);

	// no xp arrives while this message box is open, it's all given when the box closes
	private static final Pattern MSG_INVENTORY_FULL =
		Pattern.compile("Your inventory is too full to hold any more .+ salvage\\.");

	// "The cargo hold is full. It has a max capacity of 160."
	// "Your crewmate on the salvaging hook cannot salvage as the cargo hold is full."
	private static final Pattern MSG_CARGO_HOLD_FULL =
		Pattern.compile("^(?:The|Your crewmate .+ as the) cargo hold is full\\.");

	// index is boat slot
	private static final List<Integer> CARGO_INVENTORY_IDS = ImmutableList.of(
		InventoryID.SAILING_BOAT_1_CARGOHOLD,
		InventoryID.SAILING_BOAT_2_CARGOHOLD,
		InventoryID.SAILING_BOAT_3_CARGOHOLD,
		InventoryID.SAILING_BOAT_4_CARGOHOLD,
		InventoryID.SAILING_BOAT_5_CARGOHOLD
	);

	// index is boat slot
	private static final int[] BOAT_OWNED_VARBITS = {
		VarbitID.SAILING_BOAT_1_OWNED,
		VarbitID.SAILING_BOAT_2_OWNED,
		VarbitID.SAILING_BOAT_3_OWNED,
		VarbitID.SAILING_BOAT_4_OWNED,
		VarbitID.SAILING_BOAT_5_OWNED,
	};

	private static final char CONFIG_DELIMITER_PAIRS = ';';
	private static final char CONFIG_DELIMITER_KV = ':';
	private static final Splitter.MapSplitter CONFIG_SPLITTER = Splitter.on(CONFIG_DELIMITER_PAIRS)
		.withKeyValueSeparator(CONFIG_DELIMITER_KV);
	private static final Joiner.MapJoiner CONFIG_JOINER = Joiner.on(CONFIG_DELIMITER_PAIRS)
		.withKeyValueSeparator(CONFIG_DELIMITER_KV);

	// ticks after the latest withdraw/deposit click within which the inventory change must appear
	private static final int INVENTORY_DELTA_MAX_DELAY = 3;

	// timeout to invalidate a Deposit-all, needed to give time for players to walk over to it
	private static final int DEPOSIT_ALL_APPROACH_MAX_DELAY = 7;

	private static final String MENU_OPTION_DEPOSIT_ALL = "Deposit-all";
	private static final String MENU_OPTION_BANK_CARGO = "Bank-cargo";
	private static final String MENU_OPTION_TALK_TO = "Talk-to";
	private static final String MENU_OPTION_COLLECT_FROM = "Collect From";

	// "2 - Swift Gull", numbered by position in the list rather than by boat slot
	// the last boarded boat is listed separately without a number
	private static final Pattern BOAT_SELECTION_TITLE = Pattern.compile("^([1-5]) - ");

	private final Client client;
	private final ConfigManager configManager;
	private final BoatTracker boatTracker;
	private final CourierTaskTracker courierTaskTracker;

	// boat slot -> item id+count
	private final Map<Integer, Multiset<Integer>> cargoHoldItems = new HashMap<>();
	private final Map<Integer, Boolean> stackabilityCache = new HashMap<>();

	// inventory snapshot from before the first pending withdraw/deposit, null when nothing is pending
	private Multiset<Integer> memoizedInventory;

	private boolean overlayEnabled;
	private Color colourEmpty;
	private Color colourFull;

	private int pendingTicksRemaining;
	private int depositAllApproachTicksRemaining;
	private boolean pendingWithdraw;
	private boolean pendingDeposit;
	private boolean sawItemContainerUpdate;
	private boolean sawInventoryContainerUpdate;

	private final CrewBankCargoDialogue crewBankCargoDialogue = new CrewBankCargoDialogue();
	private int crewBankBoatSlot = NO_BOAT; // boat chosen for crew to unload, if not the last boarded
	private int crewBankedBoatSlot = NO_BOAT; // boat most recently unloaded, and what was in it
	private Multiset<Integer> crewBankedItems = ImmutableMultiset.of();

	private int lastXp;
	private boolean pendingJenkinsAction;
	private boolean xpDelayed;

	@Inject
	public CargoHoldTracker(Client client, ConfigManager configManager, BoatTracker boatTracker, CourierTaskTracker courierTaskTracker)
	{
		this.client = client;
		this.configManager = configManager;
		this.boatTracker = boatTracker;
		this.courierTaskTracker = courierTaskTracker;

		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_SCENE);
	}

	@Override
	public boolean isEnabled(SailingConfig config)
	{
		// always on for tracking events, conditionally display
		overlayEnabled = config.cargoHoldShowCounts();
		colourEmpty = config.cargoHoldColourEmpty();
		colourFull = config.cargoHoldColourFull();
		return true;
	}

	@Override
	public void startUp()
	{
		loadAllFromConfig();

		if (client.getGameState() == GameState.LOGGED_IN)
		{
			lastXp = client.getSkillExperience(Skill.SAILING);
		}
	}

	@Override
	public void shutDown()
	{
		cargoHoldItems.clear();
		resetInventoryDeltaState();
		crewBankCargoDialogue.reset();
		crewBankBoatSlot = NO_BOAT;
		crewBankedBoatSlot = NO_BOAT;
		crewBankedItems = ImmutableMultiset.of();
		pendingJenkinsAction = false;
		xpDelayed = false;
	}

	@Override
	public Dimension render(Graphics2D g)
	{
		if (!overlayEnabled || !SailingUtil.isSailing(client))
		{
			return null;
		}

		Boat boat = boatTracker.getBoat();
		GameObject cargoHold = boat != null ? boat.getCargoHold() : null;
		if (cargoHold == null)
		{
			return null;
		}

		int maxCapacity = maxCapacity();
		int usedCapacity = usedCapacity();
		String text = (usedCapacity != -1 ? String.valueOf(usedCapacity) : "???") + "/" + (maxCapacity != -1 ? String.valueOf(maxCapacity) : "???");
		Color textColour = ColorUtil.colorLerp(colourEmpty, colourFull, (double) usedCapacity / maxCapacity);
		Point textLocation = cargoHold.getCanvasTextLocation(g, text, 0);
		if (textLocation != null)
		{
			OverlayUtil.renderTextLocation(g, textLocation, text, textColour);
		}

		return null;
	}

	@Subscribe
	public void onRuneScapeProfileChanged(RuneScapeProfileChanged e)
	{
		loadAllFromConfig();
	}

	@Subscribe
	public void onOverheadTextChanged(OverheadTextChanged e)
	{
		Actor actor = e.getActor();
		if (!(actor instanceof NPC) ||
			!SailingUtil.isSailing(client) ||
			actor.getWorldView() != client.getLocalPlayer().getWorldView())
		{
			return;
		}

		if (MSG_CREWMATE_SALVAGES.equals(e.getOverheadText()))
		{
			// todo different ones? doesn't matter now since it's count only but will matter later
			log.trace("crewmate salvage");
			add(ItemID.SAILING_SMALL_SHIPWRECK_SALVAGE, 1);
			writeToConfig();
			return;
		}

		if (MSG_CREWMATE_SALVAGE_FULL.equals(e.getOverheadText()))
		{
			fillCargoHold();
			return;
		}

		if (JENKINS_MESSAGES.contains(e.getOverheadText()))
		{
			if (!xpDelayed)
			{
				pendingJenkinsAction = true;
			}
			else if (usedCapacity() < maxCapacity()) // he says the same things when the hold is full
			{
				log.trace("jenkins salvage without xp");
				add(ItemID.SAILING_SMALL_SHIPWRECK_SALVAGE, 1);
				writeToConfig();
			}
		}
	}

	@Subscribe
	public void onChatMessage(ChatMessage e)
	{
		if (e.getType() == ChatMessageType.SPAM || e.getType() == ChatMessageType.GAMEMESSAGE)
		{
			if (SailingUtil.isSailing(client) && isCargoHoldFullMessage(e.getMessage()))
			{
				fillCargoHold();
			}
			return;
		}

		if (e.getType() == ChatMessageType.MESBOX && MSG_INVENTORY_FULL.matcher(e.getMessage()).matches())
		{
			xpDelayed = true;
		}

		switch (crewBankCargoDialogue.onMessage(e.getType(), e.getMessage(), client.getTickCount()))
		{
			case EMPTIED:
				crewBankedBoatSlot = crewBankBoatSlot != NO_BOAT ? crewBankBoatSlot : currentBoatSlot();
				crewBankedItems = ImmutableMultiset.copyOf(cargoHold(crewBankedBoatSlot));
				crewBankBoatSlot = NO_BOAT;
				log.debug("crew banked cargo from boat {}: {}", crewBankedBoatSlot, e.getMessage());
				cargoHold(crewBankedBoatSlot).clear();
				writeToConfig(crewBankedBoatSlot);
				break;

			case NOT_EMPTIED:
				crewBankBoatSlot = NO_BOAT;
				if (crewBankedBoatSlot != NO_BOAT && cargoHold(crewBankedBoatSlot).isEmpty())
				{
					log.debug("crew couldn't bank cargo from boat {} after all", crewBankedBoatSlot);
					cargoHold(crewBankedBoatSlot).addAll(crewBankedItems);
					writeToConfig(crewBankedBoatSlot);
				}
				crewBankedBoatSlot = NO_BOAT;
				break;
		}
	}

	static boolean isCargoHoldFullMessage(String message)
	{
		return MSG_CARGO_HOLD_FULL.matcher(Text.removeTags(message)).find();
	}

	@Subscribe
	public void onStatChanged(StatChanged e)
	{
		if (e.getSkill() != Skill.SAILING || lastXp == (lastXp = e.getXp()))
		{
			return;
		}

		xpDelayed = false;
		if (pendingJenkinsAction)
		{
			log.trace("jenkins salvage");
			add(ItemID.SAILING_SMALL_SHIPWRECK_SALVAGE, 1);
			writeToConfig();
		}
	}

	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged e)
	{
		if (e.getContainerId() == InventoryID.INV)
		{
			sawInventoryContainerUpdate = true;
			return;
		}

		// choosing a boat sends the hold of every boat that has cargo, not just the current one
		int boatSlot = CARGO_INVENTORY_IDS.indexOf(e.getContainerId() & 0x4FFF);
		if (boatSlot == -1)
		{
			return;
		}

		if (boatSlot == currentBoatSlot())
		{
			sawItemContainerUpdate = true;
		}

		ItemContainer containerInv = e.getItemContainer();
		Multiset<Integer> trackedInv = cargoHold(boatSlot);
		trackedInv.clear();
		for (Item item : containerInv.getItems())
		{
			if (item == null)
			{
				continue;
			}

			if (courierTaskTracker.getTaskForItemID(item.getId()) != null)
			{
				continue;
			}

			add(boatSlot, item.getId(), item.getQuantity());
		}

		log.debug("read cargo hold inventory for boat {} from event {}", boatSlot, trackedInv);
		writeToConfig(boatSlot);
	}

	@Subscribe
	public void onGameTick(GameTick e)
	{
		pendingJenkinsAction = false;

		boolean sawInventoryUpdate = sawInventoryContainerUpdate;
		boolean sawCargoHoldUpdate = sawItemContainerUpdate;
		sawInventoryContainerUpdate = false;
		sawItemContainerUpdate = false;

		if (memoizedInventory == null)
		{
			return;
		}

		if (sawCargoHoldUpdate)
		{
			// trust the item container event over any guesswork
			resetInventoryDeltaState();
			return;
		}

		if (depositAllApproachTicksRemaining > 0)
		{
			if (!isBesideCargoHold())
			{
				if (--depositAllApproachTicksRemaining <= 0)
				{
					log.debug("pending Deposit-all expired before reaching cargo hold");
					resetInventoryDeltaState();
					return;
				}

				// only changes from the tick the player arrives count towards the deposit
				memoizedInventory = getInventoryMap();
				return;
			}

			log.debug("reached cargo hold for pending Deposit-all");
			depositAllApproachTicksRemaining = 0;
			pendingTicksRemaining = INVENTORY_DELTA_MAX_DELAY;
		}

		if (!sawInventoryUpdate)
		{
			// withdraw/deposit can resolve a few ticks later (e.g. queued, then interface closed)
			countDownPendingAction();
			return;
		}

		Multiset<Integer> oldInventory = memoizedInventory;
		Multiset<Integer> newInventory = getInventoryMap();
		log.trace("new inventory {}", newInventory);

		Multiset<Integer> withdrawn = Multisets.difference(newInventory, oldInventory); // items found in inv that weren't in prior snapshot
		log.trace("withdrawn: {}", withdrawn);

		Multiset<Integer> deposited = Multisets.difference(oldInventory, newInventory); // items missing from inv that were in prior snapshot
		log.trace("deposited: {}", deposited);

		if (withdrawn.isEmpty() && deposited.isEmpty())
		{
			// e.g. items rearranged, keep waiting for the pending action
			countDownPendingAction();
			return;
		}

		boolean expected = (withdrawn.isEmpty() || pendingWithdraw) && (deposited.isEmpty() || pendingDeposit);
		resetInventoryDeltaState();
		if (!expected)
		{
			log.debug("discarding unexpected inventory delta, withdrawn {} deposited {}", withdrawn, deposited);
			return;
		}

		Multiset<Integer> cargoHoldToUpdate = cargoHold();
		Multisets.removeOccurrences(cargoHoldToUpdate, withdrawn);
		deposited.entrySet().forEach(entry -> cargoHoldToUpdate.add(entry.getElement(), entry.getCount()));
		dropExcessUnknown(cargoHoldToUpdate, maxCapacity());

		log.debug("updated cargo hold from inventory delta {}", cargoHoldToUpdate);
		writeToConfig();
	}

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked e)
	{
		String option = e.getMenuOption();
		if (MENU_OPTION_BANK_CARGO.equals(option) || MENU_OPTION_TALK_TO.equals(option))
		{
			crewBankBoatSlot = NO_BOAT; // last boarded unless another is chosen
			return;
		}
		if (MENU_OPTION_COLLECT_FROM.equals(option))
		{
			crewBankBoatSlot = chosenBoatSlot(e.getWidget());
			log.debug("chose boat {} for crew to unload", crewBankBoatSlot);
			return;
		}

		if (MENU_OPTION_DEPOSIT_ALL.equals(option) && CargoHoldTier.fromGameObjectId(e.getId()) != null)
		{
			// deposits straight from the game object without opening the interface, possibly after walking over
			if (memoizedInventory == null)
			{
				memoizedInventory = getInventoryMap();
			}
			pendingDeposit = true;
			if (isBesideCargoHold())
			{
				depositAllApproachTicksRemaining = 0;
				pendingTicksRemaining = INVENTORY_DELTA_MAX_DELAY;
			}
			else
			{
				depositAllApproachTicksRemaining = DEPOSIT_ALL_APPROACH_MAX_DELAY;
			}
			log.debug("queued pending {} (approaching = {}) with inventory {}", option, depositAllApproachTicksRemaining > 0, memoizedInventory);
			return;
		}

		boolean withdraw = option.contains("Withdraw");
		boolean deposit = option.contains("Deposit");
		if (!withdraw && !deposit)
		{
			return;
		}

		Widget cargoHoldWidget = client.getWidget(InterfaceID.SailingBoatCargohold.UNIVERSE); // todo confirm
		if (cargoHoldWidget != null && !cargoHoldWidget.isHidden())
		{
			// keep the existing snapshot if already pending, so all queued actions resolve against it
			if (memoizedInventory == null)
			{
				memoizedInventory = getInventoryMap();
			}
			pendingTicksRemaining = INVENTORY_DELTA_MAX_DELAY;
			pendingWithdraw |= withdraw;
			pendingDeposit |= deposit;
			log.debug("queued pending {} with inventory {}", option, memoizedInventory);
		}
	}

	@Subscribe
	public void onWidgetLoaded(WidgetLoaded e)
	{
		if (e.getGroupId() != InterfaceID.SAILING_BOAT_CARGOHOLD)
		{
			return;
		}

		Widget itemsParent = client.getWidget(InterfaceID.SailingBoatCargohold.ITEMS);
		Widget itemsChild = itemsParent != null ? itemsParent.getChild(0) : null;
		if (itemsChild != null && Objects.equals(itemsChild.getText(), WIDGET_TEXT_CARGO_HOLD_EMPTY))
		{
			cargoHold().clear();
			writeToConfig();
		}
	}

	private void countDownPendingAction()
	{
		if (--pendingTicksRemaining <= 0)
		{
			log.debug("pending cargo hold action expired");
			resetInventoryDeltaState();
		}
	}

	private void resetInventoryDeltaState()
	{
		memoizedInventory = null;
		pendingTicksRemaining = 0;
		depositAllApproachTicksRemaining = 0;
		pendingWithdraw = false;
		pendingDeposit = false;
		sawItemContainerUpdate = false;
		sawInventoryContainerUpdate = false;
	}

	private boolean isBesideCargoHold()
	{
		Boat boat = boatTracker.getBoat();
		GameObject cargoHold = boat != null ? boat.getCargoHold() : null;
		Player player = client.getLocalPlayer();
		if (cargoHold == null || player == null || cargoHold.getWorldView() != player.getWorldView())
		{
			return false;
		}

		WorldPoint playerLocation = player.getWorldLocation();
		WorldPoint holdLocation = cargoHold.getWorldLocation();
		int dx = Math.abs(playerLocation.getX() - holdLocation.getX());
		int dy = Math.abs(playerLocation.getY() - holdLocation.getY());
		return dx + dy == 1;
	}

	private Multiset<Integer> cargoHold()
	{
		return cargoHold(currentBoatSlot());
	}

	private Multiset<Integer> cargoHold(int boatSlot)
	{
		return cargoHoldItems.computeIfAbsent(boatSlot, k -> HashMultiset.create());
	}

	private int currentBoatSlot()
	{
		return client.getVarbitValue(VarbitID.SAILING_LAST_PERSONAL_BOAT_BOARDED) - 1;
	}

	/**
	 * @param button the button clicked in the boat selection interface, below the title of the boat it's for
	 */
	private int chosenBoatSlot(Widget button)
	{
		Widget list = button != null ? button.getParent() : null;
		if (list == null)
		{
			return NO_BOAT;
		}

		int position = chosenBoatPosition(button.getIndex(), i ->
		{
			Widget child = list.getChild(i);
			return child != null ? child.getText() : null;
		});
		return otherBoatSlot(position, currentBoatSlot(), slot -> client.getVarbitValue(BOAT_OWNED_VARBITS[slot]) != 0);
	}

	/**
	 * @return the number in front of the chosen boat's name, or 0 for the last boarded boat
	 */
	static int chosenBoatPosition(int buttonIndex, IntFunction<String> textByIndex)
	{
		for (int i = buttonIndex - 1; i >= 0; i--)
		{
			String text = textByIndex.apply(i);
			Matcher title = BOAT_SELECTION_TITLE.matcher(text != null ? text : "");
			if (title.find())
			{
				return Integer.parseInt(title.group(1));
			}
		}

		return 0;
	}

	/**
	 * @param position 1-based position among the owned boats, leaving out the last boarded one
	 */
	static int otherBoatSlot(int position, int lastBoardedSlot, IntPredicate owned)
	{
		for (int slot = 0; slot < BOAT_OWNED_VARBITS.length; slot++)
		{
			if (slot != lastBoardedSlot && owned.test(slot) && --position == 0)
			{
				return slot;
			}
		}

		return NO_BOAT;
	}

	private void fillCargoHold()
	{
		if (fill(cargoHold(), maxCapacity()))
		{
			log.debug("cargo hold is full {}", cargoHold());
			writeToConfig();
		}
	}

	/**
	 * @return true if anything had to be added
	 */
	static boolean fill(Multiset<Integer> hold, int capacity)
	{
		int missing = capacity - hold.size();
		if (missing <= 0)
		{
			return false;
		}

		hold.add(UNKNOWN_ITEM, missing);
		return true;
	}

	// a deposit into a hold that was filled up with unknown items is some of those items
	static void dropExcessUnknown(Multiset<Integer> hold, int capacity)
	{
		if (capacity > 0 && hold.size() > capacity)
		{
			hold.remove(UNKNOWN_ITEM, hold.size() - capacity);
		}
	}

	private int usedCapacity()
	{
		return Math.min(maxCapacity(), Math.max(0, cargoHold().size()));
	}

	private int maxCapacity()
	{
		Boat boat = boatTracker.getBoat();
		if (boat == null)
		{
			return -1;
		}

		return boat.getCargoCapacity();
	}

	private Multiset<Integer> getInventoryMap()
	{
		ItemContainer inv = client.getItemContainer(InventoryID.INV);
		if (inv == null)
		{
			return ImmutableMultiset.of();
		}

		Multiset<Integer> ret = HashMultiset.create();
		for (Item item : inv.getItems())
		{
			if (item == null || item.getId() == UNKNOWN_ITEM)
			{
				continue;
			}

			// todo fix stackable items
			ret.add(item.getId());
		}

		return ret;
	}

	private void add(int item, int count)
	{
		add(currentBoatSlot(), item, count);
	}

	private void add(int boatSlot, int item, int count)
	{
		if (isStackable(item))
		{
			cargoHold(boatSlot).setCount(item, 1);
		}
		else
		{
			cargoHold(boatSlot).add(item, count);
		}
	}

	private boolean isStackable(int itemId)
	{
		assert client.isClientThread();
		return stackabilityCache.computeIfAbsent(itemId, id ->
			client.getItemDefinition(id).isStackable()
		);
	}

	private String configKey(int boatSlot)
	{
		return CONFIG_PREFIX + boatSlot;
	}

	private void loadAllFromConfig()
	{
		if (configManager.getRSProfileKey() != null)
		{
			for (int boatSlot = 0; boatSlot < 5; boatSlot++)
			{
				loadFromConfig(boatSlot);
			}
		}
	}

	private void loadFromConfig(int boatSlot)
	{
		String key = configKey(boatSlot);
		String savedInventory = configManager.getRSProfileConfiguration(SailingConfig.CONFIG_GROUP, key);
		if (savedInventory != null && !savedInventory.isEmpty()) // empty hold
		{
			Multiset<Integer> hold = cargoHold(boatSlot);
			CONFIG_SPLITTER.split(savedInventory).forEach((k, v) ->
				hold.add(Integer.parseInt(k), Integer.parseInt(v)));
			log.debug("read cargoHold {} from config {} = {}", boatSlot, key, hold);
		}
	}

	private void writeToConfig()
	{
		writeToConfig(currentBoatSlot());
	}

	private void writeToConfig(int boatSlot)
	{
		String key = configKey(boatSlot);
		Multiset<Integer> hold = cargoHold(boatSlot);
		String configValue = CONFIG_JOINER.join(hold.entrySet()
			.stream()
			.map(entry -> Map.entry(entry.getElement(), entry.getCount()))
			.iterator());

		configManager.setRSProfileConfiguration(SailingConfig.CONFIG_GROUP, key, configValue);
		log.trace("wrote cargoHold {} to config {} = {}", boatSlot, key, configValue);
	}

}
