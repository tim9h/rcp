package dev.tim9h.rcp.spi;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import dev.tim9h.rcp.event.Event;
import dev.tim9h.rcp.event.EventManager;
import dev.tim9h.rcp.util.RcpDirectories;
import javafx.scene.Node;

public interface Plugin {

	/**
	 * Returns the plugin's display name.
	 */
	public String getName();

	/**
	 * Returns the plugin identifier. By default, this is the plugin name lowercased with whitespace
	 * removed.
	 */
	public default String getId() {
		return getName().toLowerCase().replaceAll("\\s+", "");
	}

	/**
	 * Returns this plugin's persistent data directory, creating it if necessary.
	 *
	 * @throws IOException if the directory cannot be created
	 */
	public default Path getDataDirectory() throws IOException {
		return Files.createDirectories(RcpDirectories.getPluginDataDirectory(getId()));
	}

	/**
	 * Called after the plugin has been injected and before its contributions are registered.
	 */
	public default void init() {
	}

	/**
	 * Registers this plugin's event listeners. The default implementation connects {@link #onShown()},
	 * {@link #onHidden()}, and {@link #onSettingsChanged()} to the corresponding application events.
	 * Overrides should call {@code super.initBus(eventManager)} to retain these listeners.
	 */
	public default void initBus(EventManager eventManager) {
		eventManager.listen(Event.EVENT_SHOWN, _ -> onShown());
		eventManager.listen(Event.EVENT_HIDDEN, _ -> onHidden());
		eventManager.listen(Event.EVENT_SETTINGS_CHANGED, _ -> onSettingsChanged());
	}

	/**
	 * Called when the application is shown.
	 */
	public default void onShown() {
	}

	/**
	 * Called when the application is hidden.
	 */
	public default void onHidden() {
	}

	/**
	 * Called when application settings change.
	 */
	public default void onSettingsChanged() {
	}

	/**
	 * Called when the application shuts down.
	 */
	public default void onShutdown() {
	}

	/**
	 * Called on each loaded plugin after initialization has been attempted for all loaded plugins.
	 */
	public default void onAllPluginsInitialized() {
	}

	/**
	 * Returns the node to display for this plugin, if it has one.
	 *
	 * @throws IOException if the node cannot be provided
	 */
	public default Optional<Node> getNode() throws IOException {
		return Optional.empty();
	}

	/**
	 * Returns the stylesheet URL to apply to the application, if any.
	 */
	public default Optional<String> getStylesheet() {
		return Optional.empty();
	}

	/**
	 * Returns themes contributed by this plugin.
	 */
	public default List<Theme> getThemes() {
		return Collections.emptyList();
	}

	/**
	 * Returns the placement and ordering of this plugin's UI card.
	 */
	public default Gravity getGravity() {
		return new Gravity(Position.BOTTOM);
	}

	/**
	 * Returns menu items contributed by this plugin, if any.
	 */
	public default Optional<List<MenuContribution>> getMenuItems() {
		return Optional.empty();
	}

	/**
	 * Returns modes contributed by this plugin, if any.
	 */
	public default Optional<List<Mode>> getModes() {
		return Optional.empty();
	}

	/**
	 * Returns the command tree contributed by this plugin, if any.
	 */
	public default Optional<CommandNode> getCommands() {
		return Optional.empty();
	}

	/**
	 * Returns settings contributed by this plugin.
	 */
	public default Map<String, String> getSettingsContributions() {
		return Collections.emptyMap();
	}

}
