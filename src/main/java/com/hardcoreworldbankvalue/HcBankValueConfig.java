package com.hardcoreworldbankvalue;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.Range;
import net.runelite.client.config.Units;

@ConfigGroup(HcBankValueConfig.GROUP)
public interface HcBankValueConfig extends Config
{
	String GROUP = "hardcoreworldbankvalue";

	enum PriceMode
	{
		/** Median of recent confirmed fills, one vote per player */
		TRUSTED,
		/** Midpoint of the 24h average buy and sell */
		AVERAGE_24H,
		/** Midpoint of the last buy and sell */
		LAST_TRADE;

		@Override
		public String toString()
		{
			switch (this)
			{
				case TRUSTED:
					return "Trusted price";
				case AVERAGE_24H:
					return "24h average";
				default:
					return "Last trade";
			}
		}
	}

	@ConfigItem(
		keyName = "priceMode",
		name = "Price",
		description = "Which Hardcore market price to use. If an item has none, it falls back to the next one down (trusted, 24h average, last trade, best offer)",
		position = 0
	)
	default PriceMode priceMode()
	{
		return PriceMode.TRUSTED;
	}

	@ConfigItem(
		keyName = "mainGameFallback",
		name = "Main game price if no HC data",
		description = "Value items that have never traded on the Hardcore market at the main game price instead of 0",
		position = 1
	)
	default boolean mainGameFallback()
	{
		return false;
	}

	@Range(min = 1, max = 60)
	@Units(Units.MINUTES)
	@ConfigItem(
		keyName = "refreshMinutes",
		name = "Refresh every",
		description = "How often to download fresh Hardcore prices for your bank. The server only updates its answers about once a minute",
		position = 2
	)
	default int refreshMinutes()
	{
		return 2;
	}
}
