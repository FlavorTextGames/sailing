package com.duckblade.osrs.sailing.features.facilities;

import java.util.regex.Pattern;
import net.runelite.api.ChatMessageType;
import net.runelite.client.util.Text;

/**
 * Follows the dialogue of a crewmate on the dock moving the cargo hold's contents to the bank.
 * The game doesn't send the hold's contents when this happens, so the dialogue is the only signal.
 * <p>
 * A message box announces the attempt, then the crewmate says how it went, in their own words.
 */
class CrewBankCargoDialogue
{

	// "Your crew start moving the contents of the cargo hold..."
	// "[...] you manage to get Jenkins to help bank the contents of your cargo hold...." (without a ghostspeak amulet)
	private static final Pattern STARTED = Pattern.compile("(?:start moving|help bank) the contents of (?:the|your) cargo hold");

	// "The bank won't take anything from your cargo hold at the moment."
	// "They didn't take anything from your cargo hold."
	private static final Pattern BANK_FULL = Pattern.compile("(?:won't|didn't|couldn't|can't) take anything");

	// Jenkins without a ghostspeak amulet, a message box with the result follows if the player continues
	private static final Pattern UNINTELLIGIBLE = Pattern.compile("(?:wo+[ .]*)+", Pattern.CASE_INSENSITIVE);

	// the reply follows by itself 7 to 9 ticks after the message box, anything later is another conversation
	private static final int MAX_REPLY_TICKS = 20;

	enum Result
	{
		NONE,
		/** The hold has just been emptied into the bank. */
		EMPTIED,
		/** The last EMPTIED was wrong, the bank didn't take anything. */
		NOT_EMPTIED,
	}

	private static final int NEVER = -1;

	private int startedTick = NEVER;
	private boolean assumedEmptied;

	Result onMessage(ChatMessageType type, String message, int tick)
	{
		String text = Text.sanitizeMultilineText(message);
		if (type == ChatMessageType.MESBOX)
		{
			if (STARTED.matcher(text).find())
			{
				startedTick = tick;
				assumedEmptied = false;
			}
			else if (assumedEmptied && BANK_FULL.matcher(text).find())
			{
				assumedEmptied = false;
				return Result.NOT_EMPTIED;
			}
			return Result.NONE;
		}

		if (type != ChatMessageType.DIALOG || startedTick == NEVER)
		{
			return Result.NONE;
		}

		boolean inTime = tick - startedTick <= MAX_REPLY_TICKS;
		startedTick = NEVER;
		if (!inTime || BANK_FULL.matcher(text).find())
		{
			return Result.NONE;
		}

		// dialogue is "speaker|text"
		String spoken = text.substring(text.indexOf('|') + 1).trim();
		// the cargo has moved by now, and players often leave without reading what Jenkins meant
		assumedEmptied = UNINTELLIGIBLE.matcher(spoken).matches();
		return Result.EMPTIED;
	}

	void reset()
	{
		startedTick = NEVER;
		assumedEmptied = false;
	}

}
