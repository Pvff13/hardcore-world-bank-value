# Hardcore World Bank Value
Shows the value of your bank in the sidebar, priced with **Hardcore World** Grand Exchange prices instead of main game prices.

To use, enable the plugin then open your bank. The sidebar lists the contents, sortable by name, quantity or value.

## Prices
Prices come from the public market data of the [Hardcore World Tool Kit](https://github.com/Novafifth/hardcore-world-tool-kit)
server, which collects Hardcore World trades shared by its users. The plugin only reads prices; it sends nothing but
the item IDs in your bank.

- **Price** setting: *Trusted price* (median of recent confirmed trades, default), *24h average*, or *Last trade*.
  If an item has no price of that kind it falls back to the next one (then to the best open offers).
- Coins and platinum tokens are valued at face value.
- Items that have never traded on the Hardcore market are valued at 0, or at the main game price if
  *Main game price if no HC data* is on.
- Prices refresh every 2 minutes by default (*Refresh every*), and straight away when new items appear in your bank.
  The status line shows when the plugin last checked and how recent the server's prices are.

The plugin uses Hardcore prices on every world; it doesn't check which world you're on.

## Credits
Based on [Bank Value](https://github.com/spudjb/runelite-bank-value) by spudjb (BSD 2-Clause, see `LICENSE`).
