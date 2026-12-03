package com.hardcoreworldbankvalue;

import com.google.gson.Gson;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ItemID;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Hardcore World market prices from the Hardcore World Tool Kit server's public read API
 * ({@code GET v1/items?world=9000&ids=...}, no token needed). Only the items asked for are downloaded.
 */
@Slf4j
@Singleton
class HcPriceSource
{
	/** The Tool Kit's production server. Same system property as the Tool Kit, so a dev-mode override applies to both. */
	static final String DEFAULT_SERVER = "https://hardcore-ge-tracker-107023686748.europe-north1.run.app";
	static final String SERVER_PROPERTY = "hardcoreworldtoolkit.server";
	/** The id the server files every Hardcore World under. */
	private static final int HARDCORE_ECONOMY = 9000;
	private static final String USER_AGENT = "RuneLite Hardcore World Bank Value plugin (https://github.com/Pvff13/hardcore-world-bank-value)";
	/** The server refuses more than 100 ids per request ("too many ids") */
	private static final int IDS_PER_REQUEST = 100;

	@Inject
	private OkHttpClient http;

	@Inject
	private Gson gson;

	private volatile Map<Integer, ItemSummary> prices = Collections.emptyMap();
	/** Ids covered by the last successful download, including ones the market had no data for */
	private volatile Set<Integer> coveredIds = Collections.emptySet();
	/** Server time (epoch seconds) of the loaded prices, 0 if none */
	private volatile long pricesAsOf;
	/** When the last successful download finished (epoch ms), 0 if none */
	private volatile long checkedAt;
	private volatile boolean loading;

	boolean hasPrices()
	{
		return checkedAt != 0;
	}

	long getPricesAsOf()
	{
		return pricesAsOf;
	}

	long getCheckedAt()
	{
		return checkedAt;
	}

	boolean isLoading()
	{
		return loading;
	}

	/** Whether the last download already covered every one of these ids */
	boolean covers(Collection<Integer> ids)
	{
		return coveredIds.containsAll(ids);
	}

	/**
	 * Downloads these items' prices in the background, then runs {@code onDone} (on an OkHttp thread) with whether it
	 * worked. Ignored (returns false) while a download is already running.
	 */
	boolean refresh(Collection<Integer> itemIds, Consumer<Boolean> onDone)
	{
		if (loading)
		{
			return false;
		}
		String server = System.getProperty(SERVER_PROPERTY, DEFAULT_SERVER);
		HttpUrl base = HttpUrl.parse(server);
		if (base == null)
		{
			log.warn("Bad Hardcore price server URL: {}", server);
			onDone.accept(false);
			return true;
		}
		List<Integer> ids = new ArrayList<>(new TreeSet<>(itemIds));
		if (ids.isEmpty())
		{
			return false;
		}
		loading = true;

		List<List<Integer>> chunks = new ArrayList<>();
		for (int i = 0; i < ids.size(); i += IDS_PER_REQUEST)
		{
			chunks.add(ids.subList(i, Math.min(ids.size(), i + IDS_PER_REQUEST)));
		}
		Map<Integer, ItemSummary> result = Collections.synchronizedMap(new HashMap<>());
		long[] asOf = {Long.MAX_VALUE};
		AtomicInteger remaining = new AtomicInteger(chunks.size());
		boolean[] failed = {false};

		for (List<Integer> chunk : chunks)
		{
			HttpUrl url = base.newBuilder()
				.addPathSegments("v1/items")
				.addQueryParameter("world", String.valueOf(HARDCORE_ECONOMY))
				.addQueryParameter("include", "trust,fill")
				.addQueryParameter("ids", chunk.stream().map(String::valueOf).collect(Collectors.joining(",")))
				.build();
			http.newCall(new Request.Builder().url(url).header("User-Agent", USER_AGENT).get().build()).enqueue(new Callback()
			{
				@Override
				public void onFailure(Call call, IOException e)
				{
					log.debug("Hardcore price request failed", e);
					synchronized (failed)
					{
						failed[0] = true;
					}
					finish();
				}

				@Override
				public void onResponse(Call call, Response response)
				{
					try (response)
					{
						ResponseBody body = response.body();
						if (!response.isSuccessful() || body == null)
						{
							throw new IOException("HTTP " + response.code());
						}
						try (Reader reader = body.charStream())
						{
							ItemsResponse data = gson.fromJson(reader, ItemsResponse.class);
							if (data == null || data.items == null)
							{
								throw new IOException("empty response");
							}
							for (ItemSummary item : data.items)
							{
								result.put(item.id, item);
							}
							long t = data.pricesAsOf != null ? data.pricesAsOf : data.time;
							synchronized (asOf)
							{
								// Several chunks: report the oldest, so the label never overstates freshness
								asOf[0] = Math.min(asOf[0], t);
							}
						}
					}
					catch (IOException | RuntimeException e)
					{
						log.debug("Bad Hardcore price response", e);
						synchronized (failed)
						{
							failed[0] = true;
						}
					}
					finish();
				}

				private void finish()
				{
					if (remaining.decrementAndGet() != 0)
					{
						return;
					}
					boolean ok;
					synchronized (failed)
					{
						ok = !failed[0];
					}
					if (ok)
					{
						prices = new HashMap<>(result);
						coveredIds = new HashSet<>(ids);
						pricesAsOf = asOf[0];
						checkedAt = System.currentTimeMillis();
						log.debug("Loaded Hardcore prices for {} of {} items", result.size(), ids.size());
					}
					loading = false;
					onDone.accept(ok);
				}
			});
		}
		return true;
	}

	/** Coins and platinum tokens: never on the market, always face value */
	static boolean isCurrency(int itemId)
	{
		return itemId == ItemID.COINS_995 || itemId == ItemID.PLATINUM_TOKEN;
	}

	/**
	 * The Hardcore price of one item, or -1 when the market has no usable price for it.
	 * Each mode falls back to the next one down: trusted, 24h average, last trade, best bid/ask.
	 */
	long price(int itemId, HcBankValueConfig.PriceMode mode)
	{
		if (itemId == ItemID.COINS_995)
		{
			return 1;
		}
		if (itemId == ItemID.PLATINUM_TOKEN)
		{
			return 1000;
		}
		ItemSummary s = prices.get(itemId);
		if (s == null)
		{
			return -1;
		}
		Long p = null;
		switch (mode)
		{
			case TRUSTED:
				p = s.trustedPrice;
				// fall through
			case AVERAGE_24H:
				if (p == null)
				{
					p = mid(s.avgBuy24, s.avgSell24);
				}
				// fall through
			case LAST_TRADE:
				if (p == null)
				{
					p = mid(s.lastBuy, s.lastSell);
				}
				// fall through
			default:
				if (p == null)
				{
					p = mid(s.bestBid, s.bestAsk);
				}
		}
		return p == null ? -1 : p;
	}

	/** Midpoint of two prices, or whichever one exists */
	private static Long mid(Long a, Long b)
	{
		if (a == null)
		{
			return b;
		}
		if (b == null)
		{
			return a;
		}
		return (a + b) / 2;
	}

	/** Response of {@code v1/items}; field names are the server's JSON */
	private static class ItemsResponse
	{
		long time;
		Long pricesAsOf;
		List<ItemSummary> items;
	}

	private static class ItemSummary
	{
		int id;
		Long trustedPrice;
		Long avgBuy24;
		Long avgSell24;
		Long lastBuy;
		Long lastSell;
		Long bestBid;
		Long bestAsk;
	}
}
