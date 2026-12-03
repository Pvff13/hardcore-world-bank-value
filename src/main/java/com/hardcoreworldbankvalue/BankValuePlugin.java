package com.hardcoreworldbankvalue;

import com.google.inject.Provides;
import java.awt.image.BufferedImage;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import javax.inject.Inject;
import javax.swing.SwingUtilities;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.InventoryID;
import net.runelite.api.Item;
import net.runelite.api.ItemComposition;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.util.ImageUtil;

@PluginDescriptor(
	name = "Hardcore World Bank Value",
	description = "Shows the value of your bank in the sidebar using Hardcore World (HCW) market prices",
	tags = {"hcw", "hardcore", "hardcore world", "bank", "value", "price", "ge"}
)
@Slf4j
public class BankValuePlugin extends Plugin
{
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

	@Inject
	Client client;

	@Inject
	ClientThread clientThread;

	@Inject
	ClientToolbar clientToolbar;

	@Inject
	ItemManager itemManager;

	@Inject
	HcBankValueConfig config;

	@Inject
	HcPriceSource priceSource;

	private BankValuePanel panel;
	private NavigationButton navButton;

	/** The last bank contents seen, so prices can be re-applied when they refresh. Client thread only. */
	private Item[] lastBank;
	private long lastRefreshAttempt;
	private volatile boolean failedRefresh;

	@Provides
	HcBankValueConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(HcBankValueConfig.class);
	}

	@Override
	protected void startUp() throws Exception
	{
		panel = new BankValuePanel(this);

		final BufferedImage icon = ImageUtil.loadImageResource(BankValuePlugin.class, "panel_icon.png");

		navButton = NavigationButton.builder()
			.tooltip("Hardcore World Bank Value")
			.priority(5)
			.panel(panel)
			.icon(icon)
			.build();

		clientToolbar.addNavigation(navButton);
		setStatus("Open your bank to load Hardcore prices");
	}

	@Override
	protected void shutDown() throws Exception
	{
		clientToolbar.removeNavigation(navButton);
		lastBank = null;
	}

	@Subscribe
	public void onGameTick(GameTick tick)
	{
		if (lastBank != null && System.currentTimeMillis() - lastRefreshAttempt >= config.refreshMinutes() * 60_000L)
		{
			refreshPrices();
		}
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (HcBankValueConfig.GROUP.equals(event.getGroup()))
		{
			clientThread.invokeLater(this::rebuild);
		}
	}

	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged event)
	{
		if (event.getContainerId() != InventoryID.BANK.getId())
		{
			return;
		}
		lastBank = event.getItemContainer().getItems();
		// Items in the bank we have no price for yet: fetch now instead of waiting for the timer
		if (!priceSource.covers(bankItemIds()))
		{
			refreshPrices();
		}
		rebuild();
	}

	/** Ids in the last seen bank that the market could price. Client thread. */
	private Set<Integer> bankItemIds()
	{
		Set<Integer> ids = new HashSet<>();
		if (lastBank != null)
		{
			for (Item item : lastBank)
			{
				int id = item.getId();
				if (id != -1 && itemManager.canonicalize(id) == id && !HcPriceSource.isCurrency(id))
				{
					ids.add(id);
				}
			}
		}
		return ids;
	}

	/** Downloads prices for the bank's items. Client thread. */
	private void refreshPrices()
	{
		Set<Integer> ids = bankItemIds();
		if (ids.isEmpty())
		{
			return;
		}
		lastRefreshAttempt = System.currentTimeMillis();
		boolean started = priceSource.refresh(ids, ok ->
		{
			failedRefresh = !ok;
			clientThread.invokeLater(this::rebuild);
		});
		if (started && !priceSource.hasPrices())
		{
			setStatus("Loading Hardcore prices...");
		}
	}

	/** Re-prices the last seen bank. Client thread. */
	private void rebuild()
	{
		if (lastBank == null)
		{
			setStatus("Open your bank to load Hardcore prices");
			return;
		}
		if (!priceSource.hasPrices())
		{
			if (failedRefresh)
			{
				setStatus("Couldn't load Hardcore prices, retrying in " + config.refreshMinutes() + " min");
			}
			return;
		}

		final HcBankValueConfig.PriceMode mode = config.priceMode();
		final boolean fallback = config.mainGameFallback();
		final List<CachedItem> cachedItems = new ArrayList<>(lastBank.length);
		int unpriced = 0;
		for (Item item : lastBank)
		{
			if (item.getId() == -1 || itemManager.canonicalize(item.getId()) != item.getId())
			{
				continue;
			}
			long itemPrice = priceSource.price(item.getId(), mode);
			if (itemPrice < 0)
			{
				unpriced++;
				itemPrice = fallback ? itemManager.getItemPrice(item.getId()) : 0;
			}
			ItemComposition itemDefinition = client.getItemDefinition(item.getId());
			cachedItems.add(new CachedItem(item.getId(), item.getQuantity(), itemDefinition.getName(), itemPrice));
		}

		StringBuilder status = new StringBuilder()
			.append("Checked ").append(clock(priceSource.getCheckedAt() / 1000))
			.append(" · prices from ").append(clock(priceSource.getPricesAsOf()));
		if (failedRefresh)
		{
			status.append("<br>Last check failed, retrying");
		}
		if (unpriced > 0)
		{
			status.append("<br>").append(unpriced).append(" item").append(unpriced == 1 ? "" : "s").append(" with no HC price")
				.append(fallback ? " (main game price used)" : " (valued at 0)");
		}
		setStatus(status.toString());

		SwingUtilities.invokeLater(() -> panel.populate(cachedItems));
	}

	private static String clock(long epochSeconds)
	{
		return TIME.format(Instant.ofEpochSecond(epochSeconds).atZone(ZoneId.systemDefault()));
	}

	private void setStatus(String text)
	{
		SwingUtilities.invokeLater(() -> panel.setStatus(text));
	}
}
