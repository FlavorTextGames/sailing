package com.duckblade.osrs.sailing.features.facilities;

import com.duckblade.osrs.sailing.features.facilities.CrewBankCargoDialogue.Result;
import net.runelite.api.ChatMessageType;
import org.junit.Assert;
import org.junit.Test;

public class CrewBankCargoDialogueTest
{

	private static final String STARTED = "Your crew start moving the contents of the cargo hold...";
	private static final String STARTED_JENKINS = "With a confusing mixture of flailing and hand gestures, you manage to get Jenkins to help bank the contents of your cargo hold....";
	private static final String UNINTELLIGIBLE = "Cabin Boy Jenkins|Woooo wooo wooooo woooo.";
	private static final String SUCCESS = "Ex-Captain Siad|Job's done, Captain! Everything from your cargo hold is now in your bank.";

	private final CrewBankCargoDialogue dialogue = new CrewBankCargoDialogue();
	private int tick = 100;

	@Test
	public void emptiesWhenCrewmateReportsSuccess()
	{
		assertEmptied("Jobless Jim|Yep, yer cargo hold's barren now. All's in yer' bank.");
		assertEmptied(SUCCESS);
		assertEmptied("Cabin Boy Jenkins|Well, nobody seemed t' understand a word of me, but all yer stuff is now in yer bank.");
	}

	@Test
	public void handlesLineBreaks()
	{
		assertNone(mesbox("Your crew start moving the contents of the<br>cargo hold..."));
		Assert.assertEquals(Result.EMPTIED, npc("Ex-Captain Siad|Job's done, Captain! Everything from your cargo<br>hold is now in your bank."));
	}

	@Test
	public void keepsContentsWhenBankIsFull()
	{
		assertNone(mesbox(STARTED));
		assertNone(npc("Jobless Jim|Bank be a dead fiddle 'n all that. They didn't take<br>anything from your cargo hold."));
		assertNone(mesbox(STARTED));
		assertNone(npc("Ex-Captain Siad|The bank won't take anything from your cargo hold at the moment. Damn bureaucrats..."));
	}

	// recorded in game: the player left before the message box with the result
	@Test
	public void emptiesWhenPlayerLeavesUnintelligibleJenkins()
	{
		assertNone(npc(UNINTELLIGIBLE));
		assertNone(mesbox(STARTED_JENKINS));
		Assert.assertEquals(Result.EMPTIED, npc(UNINTELLIGIBLE));

		tick += 1000;
		assertNone(mesbox("This shipwreck has already been plundered. Perhaps there's another one nearby?"));
		assertNone(mesbox("You cannot board your boat as it is currently docked at the Void Knights' Outpost."));
		assertNone(npc(UNINTELLIGIBLE));
		assertNone(mesbox("You get the feeling this is going to be a challenging conversation."));
	}

	@Test
	public void unintelligibleJenkinsReportsSuccessOnce()
	{
		assertNone(mesbox(STARTED_JENKINS));
		Assert.assertEquals(Result.EMPTIED, npc(UNINTELLIGIBLE));
		assertNone(mesbox("You think Jenkins is trying to tell you that all of the items from your cargo hold are now in your bank."));
	}

	@Test
	public void unintelligibleJenkinsReportsBankFull()
	{
		assertNone(mesbox(STARTED_JENKINS));
		Assert.assertEquals(Result.EMPTIED, npc(UNINTELLIGIBLE));
		Assert.assertEquals(Result.NOT_EMPTIED, mesbox("You think Jenkins is trying to tell you that the bank won't take anything from your cargo hold."));
	}

	@Test
	public void ignoresMessagesWithoutTransferStarting()
	{
		assertNone(npc("Jobless Jim|Yer hold's already empty, Cap'n."));
		assertNone(npc("Jobless Jim|Time to earn me shorts..."));
		assertNone(dialogue.onMessage(ChatMessageType.PUBLICCHAT, STARTED, tick));
		assertNone(npc(SUCCESS));
	}

	@Test
	public void otherMessagesDoNotEndTheTransfer()
	{
		assertNone(mesbox(STARTED));
		assertNone(dialogue.onMessage(ChatMessageType.PUBLICCHAT, "hello", tick));
		assertNone(mesbox("Your inventory is too full to hold any more plundered salvage."));
		Assert.assertEquals(Result.EMPTIED, npc(SUCCESS));
	}

	@Test
	public void laterConversationIsNotTheReply()
	{
		assertNone(mesbox(STARTED));
		tick += 50;
		assertNone(npc("Banker|Good day, how may I help you?"));
	}

	@Test
	public void resetForgetsTransfer()
	{
		assertNone(mesbox(STARTED));
		dialogue.reset();
		assertNone(npc(SUCCESS));
	}

	private void assertEmptied(String reply)
	{
		assertNone(mesbox(STARTED));
		Assert.assertEquals(reply, Result.EMPTIED, npc(reply));
		assertNone(npc(reply));
	}

	private static void assertNone(Result result)
	{
		Assert.assertEquals(Result.NONE, result);
	}

	private Result mesbox(String message)
	{
		return dialogue.onMessage(ChatMessageType.MESBOX, message, tick);
	}

	private Result npc(String message)
	{
		tick += 9;
		return dialogue.onMessage(ChatMessageType.DIALOG, message, tick);
	}

}
