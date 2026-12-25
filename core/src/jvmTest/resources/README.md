Made with the signal generator and test bench of the firmware, `tools/pm5_sniff_sim`, not with real cards:

- `session.trace`: type A, B and FeliCa sessions with random data. `session.csv`: the desktop client's `trace export` of it
- `session.wire`: the same as the live packets of the firmware's sender
- `polling.wire`: a reader that polls for 30 rounds without a card, then for a type A and a type B card. The signal is
  marked as too strong and the card as too weak
- `capabilities.bin`: the answer of a PM5 to `CMD_CAPABILITIES`
- `emv.trace`, `emv.field`: activation, an EMV transaction and field events, plan `full`: `signal_gen 1 20 40 1 full`
- `collide.trace`, `collide.field`: several cards that answer at once, plan `collide`: `signal_gen 2 150 90 0 collide`.
- `reader_sound.trace`, `reader_careless.trace` and their `.field`: a card that sends what no card may, plan
  `pcd_exceptions`: `signal_gen 3 0 20 1 pcd_exceptions`, the second with `PCDX=1`, a reader that goes on as if the
  answers were good. These and the two above through `testbench 1181`, these with the sniffer of pull request 5 of the
  firmware: the one before it loses the late answer
- `faultcard_*.trace`: what `hf 14a faultsim` and `hf 14b faultsim` answer, each fault twice but for `chain-long`, to a
  sound and a careless reader. From `tools/faultcard_test` of the firmware: `test_faultcard <folder>`, no sniffer in it

## recorded

Recordings of real cards and readers with older hardware, copied without a change from the folder `traces` of the
Proxmark3 repository (GPL-3.0). None of them was made with a Proxmark 5.
