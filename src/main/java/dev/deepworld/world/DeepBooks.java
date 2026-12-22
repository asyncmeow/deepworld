package dev.deepworld.world;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.deepworld.DeepWorld;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.WrittenBookContent;

import java.io.Reader;
import java.util.ArrayList;
import java.util.List;

/**
 * Written books whose text lives in data files, {@code data/<namespace>/books/<name>.json}:
 * {@code {"title": "...", "author": "...", "pages": ["page 1", "page 2", ...]}}. Read from the
 * server's data packs when the book is made, so a datapack can override the text.
 */
public final class DeepBooks {
	private DeepBooks() {
	}

	public static ItemStack load(MinecraftServer server, String name) {
		var id = DeepWorld.id("books/" + name + ".json");
		String title = name;
		String author = "unknown";
		List<Filterable<Component>> pages = new ArrayList<>();
		var resource = server.getResourceManager().getResource(id);
		if (resource.isPresent()) {
			try (Reader reader = resource.get().openAsReader()) {
				JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
				title = json.has("title") ? json.get("title").getAsString() : title;
				author = json.has("author") ? json.get("author").getAsString() : author;
				JsonArray array = json.getAsJsonArray("pages");
				for (var page : array) {
					pages.add(Filterable.passThrough(Component.literal(page.getAsString())));
				}
			} catch (Exception e) {
				DeepWorld.LOGGER.warn("Couldn't read book {}", id, e);
			}
		} else {
			DeepWorld.LOGGER.warn("Book {} not found", id);
		}
		if (pages.isEmpty()) {
			pages.add(Filterable.passThrough(Component.literal("(The pages are blank.)")));
		}
		ItemStack book = new ItemStack(Items.WRITTEN_BOOK);
		book.set(DataComponents.WRITTEN_BOOK_CONTENT, new WrittenBookContent(Filterable.passThrough(title), author, 2, pages, true));
		return book;
	}
}
