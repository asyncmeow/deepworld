# content: notes for agents

Custom blocks and items go through Polymer (`polymer-core`, `polymer-resource-pack`,
`polymer-virtual-entity`, 0.19.1). Not `polymer-bundled` (its auto-host pushes a pack on join;
Deep World's pack must wait for the reveal) and not `polymer-blocks` (note-block carriers flash
when a neighbour changes, and note blocks are obtainable in survival).

## Blocks

Two ways to give a block its own look:
- `TexturedBlock`: shown as a jigsaw block state that the pack retextures (`JigsawCarrier`
  writes the pack's `jigsaw.json`). At most 12. Jigsaws never change from neighbours and can't
  be had in survival; their editor opens only for ops in creative. Used by the ore.
- `DisplayedBlock`: shown as a vanilla stand-in block, with an item display drawing the real
  model over it for players with the pack. No limit; the stand-in's sounds, particles and
  client-side mining apply, so match its hardness. Used by the cushion and column.

Players without the pack get the vanilla stand-in, so pick stand-ins that look plausible.

## Items

- Each item has a vanilla stand-in (the client's base item). Override `getPolymerItemModel` to
  send the item's own model only to players with the pack (`UpdraftItems.model`), or Polymer
  sends the stand-in's.
- Set plain-text names through `DefaultItemComponentEvents.MODIFY` (`DeepContent.name`): a name
  set in the item's properties is replaced by the default translation key, which vanilla
  clients can't translate.
- Polymer copies many components to the client. Don't use components that name Deep World
  items or registries vanilla clients don't know (a glider repairable with shards disconnected
  the client).
- New recipes need a recipe advancement under `data/deepworld/advancement/recipes/` so players
  discover them in-game.

## The pack

Polymer builds it (`DeepPack.buildZip`, with `deepworld_pack/` and the jigsaw blockstates added
on `RESOURCE_PACK_CREATION_EVENT`); `DeepPack` serves and pushes it. Its pack id is Polymer's
main UUID, so Polymer tracks who has it from the clients' replies. Don't call
`PolymerResourcePackUtils.setPlayerStatus` (it throws in this version).

## Client block states that depend on the player

Polymer changes a player's pack status on the network thread. A chunk packet is measured and then written, so a
`getPolymerBlockState` whose answer changes in between crashes the server. `TexturedBlock` settles it once a packet
(`beginChunkPacket`, from `ClientboundLevelChunkPacketDataMixin`); any new block whose state depends on the player must too.

## Hook and columns

- The hook is held to stay on: it has a long-use `CONSUMABLE` (Polymer passes it on), since clients only report right-click
  as held while the item is being used, and `USE_EFFECTS` without the slowdown. Tests must hold the key (`down use`).
- Whatever takes a player's gravity away must call `connection.resetFlyingTicks()` when it gives it back, or they're kicked for flying.
- Let go of within `GrapplingHook.CLICK` ticks, the hook was clicked: the pull carries on by itself.
- Polymer only adds a block's display when it's placed or its chunk loads. Anything that swaps in sections must do it itself
  (`SectionCopier.attachDisplays`). The display also ticks the block (`DisplayedBlock.tickNear`), which is where a column's wind comes from.
- Columns: `Updraft.ride`. A `ColumnBlock` in a ring of copper bulbs lights them (the lift shaft's missing block).

## Drill and charge

- The drill has no durability; its charge is the `deepworld:drill_charge` component, in swings
  (`UpdraftDrill.SWINGS_PER_SHARD` a shard), not sent to clients. The charge's reach is
  `RockBlast.DEFAULT_ENERGY`, `DEFAULT_REACH` and so on (`/deepworld charge` changes and saves them in the config, `DeepConfig`). Both are set against counted ore: a hole's rock holds about 1.7 / 3.3 / 2.3 shards per
  100 layers (above -700 / to -1400 / below), the drill burns about 1.1 and the charge at least 65. Recount if the
  updraft placements change.
- Clients are told the drill is a bundle of shards (`modifyBasePolymerItemStack`), so its clicks must follow vanilla's
  `BundleItem` exactly or they flicker. A client restarts the block it's mining if its held item changes, and Polymer
  copies all of an item's data to clients, so `getPolymerItemStack` rounds the charge. Its client item has
  `hand_animation_on_swap` off, so the hand doesn't bob when it changes.
- Enchantments are sent to clients, so `breadth.json` lists no items, and the drill is allowed in code
  (`EnchantmentEvents.ALLOW_ENCHANTING`).
- A spiked charge is a vanilla interaction and an item display; its shards and face are tags on the interaction.
- `ProtectedAreas` is what a charge won't touch. Add new structures there.
- `RecorderWatchers`: the stand-in players of ServerReplay's area recordings, so Polymer's displays are recorded (the hooks are in `mixin/compat/`). Polymer's `setPlayerStatus` always throws (0.19.1); the pack is set on the
  connection instead (`DeepPack.giveTo`). An exception while a recording starts crashes the server on the next tick (the half-started recorder stays registered), so test after updating either mod.
