Made with the signal generator and test bench of the firmware, `tools/pm5_sniff_sim`, not with real cards:

- `session.trace`: type A, B and FeliCa sessions with random data. `session.csv`: the desktop client's `trace export` of it
- `session.wire`: the same as the live packets of the firmware's sender
- `polling.wire`: a reader that polls for 30 rounds without a card, then for a type A and a type B card. The signal is
  marked as too strong and the card as too weak
- `capabilities.bin`: the answer of a PM5 to `CMD_CAPABILITIES`
