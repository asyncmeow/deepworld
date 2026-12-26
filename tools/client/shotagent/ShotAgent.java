import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.ContainerInput;

import java.io.File;
import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Test-client only (tools/client/vanilla_client.py launch --shots): a Java agent, not a mod, so the
 * client stays vanilla. Hides the HUD once in a world, and for every file "<name>.req" that appears
 * in <gameDir>/shot-requests, takes a screenshot with the game's own F2 code into
 * <gameDir>/screenshots/<name>.png, then writes "<name>.done" next to the request.
 *
 * <p>It can also play: "<name>.act" holds one action a line (see {@link #act}), pressing the game's own key bindings, so
 * everything goes through the vanilla client's code. Results go in "<name>.done". The real mouse is never captured.
 */
public final class ShotAgent {
	private static volatile boolean showHud;

	/** Methods made to do nothing, so the client never moves, captures or hides the real mouse, comes to the front, or hears that mouse. */
	private static final java.util.Map<String, java.util.Set<String>> SILENCED = java.util.Map.of(
		"org/lwjgl/sdl/SDLMouse", java.util.Set.of("SDL_WarpMouseInWindow", "SDL_WarpMouseGlobal", "SDL_SetWindowRelativeMouseMode", "SDL_CaptureMouse",
			"SDL_HideCursor", "SDL_ShowCursor"),
		"org/lwjgl/sdl/SDLVideo", java.util.Set.of("SDL_SetWindowMouseGrab", "SDL_RaiseWindow"),
		"com/mojang/blaze3d/platform/SDLEventHandler", java.util.Set.of("handleMouseMotionEvent", "handleMouseButtonEvent", "handleMouseWheelEvent"));

	private static byte[] silence(String type, byte[] code) {
		var names = SILENCED.get(type);
		if (names == null) {
			return null;
		}
		try {
			return java.lang.classfile.ClassFile.of().transformClass(java.lang.classfile.ClassFile.of().parse(code), (out, element) -> {
				if (element instanceof java.lang.classfile.MethodModel method && names.contains(method.methodName().stringValue())
					&& "VZ".contains(method.methodTypeSymbol().returnType().descriptorString())) {
					boolean says = method.methodTypeSymbol().returnType().descriptorString().equals("Z");
					out.withMethodBody(method.methodName(), method.methodType(), method.flags().flagsMask(), body -> {
						if (says) {
							body.iconst_1().ireturn();
						} else {
							body.return_();
						}
					});
					System.out.println("shot agent: silenced " + type + "." + method.methodName().stringValue());
				} else {
					out.with(element);
				}
			});
		} catch (Throwable t) {
			// Without this the client would take the owner's mouse.
			t.printStackTrace();
			Runtime.getRuntime().halt(1);
			return null;
		}
	}

	public static void premain(String args, Instrumentation instrumentation) {
		instrumentation.addTransformer(new java.lang.instrument.ClassFileTransformer() {
			@Override
			public byte[] transform(ClassLoader loader, String type, Class<?> old, java.security.ProtectionDomain domain, byte[] code) {
				return silence(type, code);
			}
		});
		if (System.getProperty("audiotest.ticks") != null) {
			Thread ticks = new Thread(ShotAgent::logTicks, "audiotest-ticks");
			ticks.setDaemon(true);
			ticks.start();
		}
		Thread thread = new Thread(ShotAgent::run, "deepworld-shot-agent");
		thread.setDaemon(true);
		thread.start();
	}

	/** Audio test (throwaway): writes when each client sound tick happened, and the frames so far, to the file in -Daudiotest.ticks. */
	private static void logTicks() {
		try (var out = new java.io.PrintWriter(System.getProperty("audiotest.ticks"))) {
			int last = -1;
			while (true) {
				Thread.sleep(1);
				Minecraft mc = Minecraft.getInstance();
				if (mc == null || mc.level == null) {
					continue;
				}
				int tick = get(net.minecraft.client.sounds.SoundEngine.class, engine(mc), "tickCount");
				if (tick != last) {
					out.println(System.nanoTime() + "," + tick + "," + mc.getFps());
					out.flush();
					last = tick;
				}
			}
		} catch (Throwable t) {
			t.printStackTrace();
		}
	}

	private static Object field(Class<?> type, Object of, String name) throws Exception {
		var field = type.getDeclaredField(name);
		field.setAccessible(true);
		return field.get(of);
	}

	private static Object engine(Minecraft mc) throws Exception {
		return field(net.minecraft.client.sounds.SoundManager.class, mc.getSoundManager(), "soundEngine");
	}

	private static void run() {
		Path dir = null;
		while (true) {
			try {
				Thread.sleep(250);
				Minecraft mc = Minecraft.getInstance();
				if (mc == null || mc.gameDirectory == null) {
					continue;
				}
				if (dir == null) {
					dir = mc.gameDirectory.toPath().resolve("shot-requests");
					Files.createDirectories(dir);
				}
				mc.execute(() -> {
					if (mc.level != null && mc.gui.hud.isHidden() == showHud) {
						mc.gui.hud.toggle();
					}
				});
				List<Path> requests;
				try (var files = Files.list(dir)) {
					requests = files.filter(p -> p.toString().endsWith(".req") || p.toString().endsWith(".act")).sorted().toList();
				}
				for (Path request : requests) {
					String file = request.getFileName().toString();
					String name = file.substring(0, file.length() - 4);
					List<String> actions = file.endsWith(".act") ? Files.readAllLines(request) : List.of("shot " + name);
					Files.delete(request);
					StringBuilder result = new StringBuilder();
					for (String action : actions) {
						if (!action.isBlank()) {
							String said;
							try {
								said = act(mc, action.trim().split(" "));
							} catch (Throwable t) {
								said = "error: " + t;
							}
							result.append(action).append(" -> ").append(said).append('\n');
						}
					}
					// Renamed into place, so a reader never sees half of it.
					Path part = dir.resolve(name + ".part");
					Files.writeString(part, result);
					Files.move(part, dir.resolve(name + ".done"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
				}
			} catch (Throwable t) {
				t.printStackTrace();
			}
		}
	}

	private static KeyMapping key(Minecraft mc, String name) {
		return switch (name) {
			case "attack" -> mc.options.keyAttack;
			case "use" -> mc.options.keyUse;
			case "shift" -> mc.options.keyShift;
			case "forward" -> mc.options.keyUp;
			case "jump" -> mc.options.keyJump;
			default -> throw new IllegalArgumentException(name);
		};
	}

	/**
	 * One action: "shot name", "wait ms", "hud on|off", "slot 0-8", "down|up|click attack|use|shift|forward", "looking",
	 * "count x y z x y z" (blocks the client sees in a box), "me", "menu", "move slot" (shift-click), "close", "respawn", "command <text>" (sent as if typed in chat, no slash),
	 * "tab" (creative's own inventory tab), "mouse slot 1|3" (a real left (1) or right (3) mouse click, as SDL numbers them, on an inventory slot, 0-8 the hotbar,
	 * for creative, whose screen handles clicks itself), "items" (cursor and inventory), "inventory" (opens it), "pick slot 0|1" (left or right click), "cursor" (what's on it), "lore slot", "bundle slot", "hover slot".
	 */
	private static String act(Minecraft mc, String[] a) throws Exception {
		if (a[0].equals("wait")) {
			Thread.sleep(Long.parseLong(a[1]));
			return "ok";
		}
		CompletableFuture<String> said = new CompletableFuture<>();
		mc.execute(() -> {
			try {
				if (a[0].equals("shot")) {
					Screenshot.grab(mc.gameDirectory, a[1] + ".png", mc.gameRenderer.mainRenderTarget(), 1, message -> said.complete(message.getString()));
				} else {
					said.complete(now(mc, a));
				}
			} catch (Throwable t) {
				said.completeExceptionally(t);
			}
		});
		return said.get(20, java.util.concurrent.TimeUnit.SECONDS);
	}

	private static int get(Class<?> type, Object of, String name) throws Exception {
		var field = type.getDeclaredField(name);
		field.setAccessible(true);
		return field.getInt(of);
	}

	private static void set(Object of, String name, double value) throws Exception {
		var field = of.getClass().getDeclaredField(name);
		field.setAccessible(true);
		field.setDouble(of, value);
	}

	private static String now(Minecraft mc, String[] a) throws Exception {
		switch (a[0]) {
			case "hud" -> showHud = a[1].equals("on");
			case "slot" -> mc.player.getInventory().setSelectedSlot(Integer.parseInt(a[1]));
			case "down", "click" -> {
				// Mining only goes on while the game thinks it has the mouse; this doesn't take the real one.
				var grabbed = mc.mouseHandler.getClass().getDeclaredField("mouseGrabbed");
				grabbed.setAccessible(true);
				grabbed.setBoolean(mc.mouseHandler, true);
				KeyMapping key = key(mc, a[1]);
				KeyMapping.click(key.getDefaultKey());
				if (a[0].equals("down")) {
					key.setDown(true);
				}
			}
			case "up" -> key(mc, a[1]).setDown(false);
			case "looking" -> {
				if (mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit) {
					return hit.getType() + " " + hit.getBlockPos().toShortString() + " " + hit.getDirection() + " " + mc.level.getBlockState(hit.getBlockPos());
				}
				return mc.hitResult instanceof net.minecraft.world.phys.EntityHitResult hit ? "entity " + hit.getEntity() : String.valueOf(mc.hitResult);
			}
			case "count" -> {
				int solid = 0;
				int[] c = new int[6];
				for (int i = 0; i < 6; i++) {
					c[i] = Integer.parseInt(a[i + 1]);
				}
				for (BlockPos pos : BlockPos.betweenClosed(c[0], c[1], c[2], c[3], c[4], c[5])) {
					if (!mc.level.getBlockState(pos).isAir()) {
						solid++;
					}
				}
				return solid + " blocks";
			}
			case "me" -> {
				return mc.player.position() + " moving " + mc.player.getDeltaMovement() + " health " + mc.player.getHealth()
					+ " holding " + mc.player.getMainHandItem() + " damage " + mc.player.getMainHandItem().getDamageValue();
			}
			case "menu" -> {
				StringBuilder out = new StringBuilder(mc.player.containerMenu.getClass().getSimpleName());
				for (var slot : mc.player.containerMenu.slots) {
					if (slot.hasItem()) {
						out.append(" | ").append(slot.index).append(": ").append(slot.getItem()).append(' ').append(slot.getItem().getHoverName().getString());
					}
				}
				return out.toString();
			}
			case "move" -> mc.gameMode.handleContainerInput(mc.player.containerMenu.containerId, Integer.parseInt(a[1]), 0, ContainerInput.QUICK_MOVE, mc.player);
			case "inventory" -> mc.gui.setScreen(new net.minecraft.client.gui.screens.inventory.InventoryScreen(mc.player));
			case "pick" -> {
				mc.gameMode.handleContainerInput(mc.player.containerMenu.containerId, Integer.parseInt(a[1]), Integer.parseInt(a[2]), ContainerInput.PICKUP, mc.player);
				// What the client guesses before the server answers.
				return "cursor " + mc.player.containerMenu.getCarried() + ", slot " + mc.player.containerMenu.getSlot(Integer.parseInt(a[1])).getItem();
			}
			case "cursor" -> {
				return mc.player.containerMenu.getCarried().toString();
			}
			case "lore" -> {
				var lore = mc.player.containerMenu.getSlot(Integer.parseInt(a[1])).getItem().get(net.minecraft.core.component.DataComponents.LORE);
				return lore == null ? "none" : lore.lines().stream().map(line -> line.getString()).toList().toString();
			}
			case "bundle" -> {
				var contents = mc.player.containerMenu.getSlot(Integer.parseInt(a[1])).getItem().get(net.minecraft.core.component.DataComponents.BUNDLE_CONTENTS);
				return contents == null ? "not a bundle" : contents.itemCopies().map(stack -> stack.getCount() + " " + stack.getHoverName().getString()).toList().toString();
			}
			case "hover" -> {
				var screen = mc.gui.screen();
				var slot = mc.player.containerMenu.getSlot(Integer.parseInt(a[1]));
				Class<?> type = net.minecraft.client.gui.screens.inventory.AbstractContainerScreen.class;
				double scale = mc.getWindow().getScreenWidth() / (double) mc.getWindow().getGuiScaledWidth();
				set(mc.mouseHandler, "xpos", (get(type, screen, "leftPos") + slot.x + 8) * scale);
				set(mc.mouseHandler, "ypos", (get(type, screen, "topPos") + slot.y + 8) * scale);
			}
			case "tab" -> {
				var screen = mc.gui.screen();
				var show = screen.getClass().getDeclaredMethod("showTab", net.minecraft.world.item.CreativeModeTab.class);
				show.setAccessible(true);
				show.invoke(screen, net.minecraft.core.registries.BuiltInRegistries.CREATIVE_MODE_TAB.getValue(
					net.minecraft.resources.Identifier.withDefaultNamespace("inventory")));
			}
			case "mouse" -> {
				var screen = (net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>) mc.gui.screen();
				int wanted = Integer.parseInt(a[1]);
				var slot = screen.getMenu().slots.stream()
					.filter(s -> s.container == mc.player.getInventory() && real(s).getContainerSlot() == wanted).findFirst().orElseThrow();
				Class<?> type = net.minecraft.client.gui.screens.inventory.AbstractContainerScreen.class;
				double scale = mc.getWindow().getScreenWidth() / (double) mc.getWindow().getGuiScaledWidth();
				set(mc.mouseHandler, "xpos", (get(type, screen, "leftPos") + slot.x + 8) * scale);
				set(mc.mouseHandler, "ypos", (get(type, screen, "topPos") + slot.y + 8) * scale);
				var press = mc.mouseHandler.getClass().getDeclaredMethod("onButton", long.class, net.minecraft.client.input.MouseButtonInfo.class, int.class);
				press.setAccessible(true);
				var button = new net.minecraft.client.input.MouseButtonInfo(Integer.parseInt(a[2]), 0);
				press.invoke(mc.mouseHandler, mc.getWindow().handle(), button, 1);
				press.invoke(mc.mouseHandler, mc.getWindow().handle(), button, 0);
				return items(mc);
			}
			case "items" -> {
				return items(mc);
			}
			case "command" -> mc.player.connection.sendCommand(String.join(" ", java.util.Arrays.copyOfRange(a, 1, a.length)));
			// Audio test (throwaway): "volume <category> <0-1>" is what the slider's callback does; "audio" is the sound engine's own state; "quit" ends the game cleanly.
			case "volume" -> mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.valueOf(a[1].toUpperCase())).set(Double.parseDouble(a[2]));
			case "audio" -> {
				Class<?> type = net.minecraft.client.sounds.SoundEngine.class;
				StringBuilder out = new StringBuilder("fps " + mc.getFps() + " gains " + field(type, engine(mc), "gainBySource") + " biome "
					+ mc.level.getBiome(mc.player.blockPosition()).getRegisteredName() + " x " + mc.player.getX() + " playing");
				for (Object sound : ((java.util.Map<?, ?>) field(type, engine(mc), "instanceToChannel")).keySet()) {
					out.append(' ').append(((net.minecraft.client.resources.sounds.SoundInstance) sound).getIdentifier());
				}
				return out.toString();
			}
			case "quit" -> mc.stop();
			case "respawn" -> mc.player.respawn();
			case "close" -> mc.player.closeContainer();
			default -> throw new IllegalArgumentException(a[0]);
		}
		return "ok";
	}

	/** Creative's inventory tab wraps the inventory's slots, numbering them its own way. */
	private static net.minecraft.world.inventory.Slot real(net.minecraft.world.inventory.Slot slot) {
		try {
			var target = slot.getClass().getDeclaredField("target");
			target.setAccessible(true);
			return (net.minecraft.world.inventory.Slot) target.get(slot);
		} catch (ReflectiveOperationException e) {
			return slot;
		}
	}

	private static String items(Minecraft mc) {
		var screen = mc.gui.screen();
		var menu = screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> open ? open.getMenu() : mc.player.containerMenu;
		StringBuilder out = new StringBuilder(screen == null ? "no screen" : screen.getClass().getSimpleName());
		out.append(", cursor ").append(name(menu.getCarried()));
		for (int i = 0; i < 36; i++) {
			var stack = mc.player.getInventory().getItem(i);
			if (!stack.isEmpty()) {
				out.append(" | ").append(i).append(": ").append(name(stack));
			}
		}
		return out.toString();
	}

	private static String name(net.minecraft.world.item.ItemStack stack) {
		return stack.isEmpty() ? "nothing" : stack.getCount() + " " + stack.getHoverName().getString();
	}

	private ShotAgent() {
	}
}
