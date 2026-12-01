package dev.tim9h.rcp.cli;

import java.awt.Desktop;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IllegalFormatException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.Logger;

import com.google.inject.Inject;

import dev.tim9h.rcp.cli.query.InputConverter;
import dev.tim9h.rcp.controls.AnimatedLabel;
import dev.tim9h.rcp.controls.CcTextField;
import dev.tim9h.rcp.event.Event;
import dev.tim9h.rcp.event.EventManager;
import dev.tim9h.rcp.logging.InjectLogger;
import dev.tim9h.rcp.settings.Settings;
import dev.tim9h.rcp.spi.CommandNode;
import dev.tim9h.rcp.spi.Gravity;
import dev.tim9h.rcp.spi.Plugin;
import dev.tim9h.rcp.spi.Position;
import dev.tim9h.rcp.spi.TreeNode;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.text.Text;

public class CliView implements Plugin {

	public static final String SETTING_QUERYDELAY = "cli.query.delay";

	static final String SETTING_SEARCH_URL = "cli.url.search";

	public static final String SETTING_SUGGEST_URL = "cli.url.suggest";

	private static final ExecutorService BROWSER_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
		var thread = new Thread(r, "cli-browser");
		thread.setDaemon(true);
		return thread;
	});

	@InjectLogger
	private Logger logger;

	@Inject
	private InputConverter ic;

	@Inject
	private AnimatedLabel lblInterpretation;

	@Inject
	private AnimatedLabel lblResponse;

	@Inject
	private CcTextField tfiInput;

	@Inject
	private Settings settings;

	@Inject
	private EventManager eventManager;

	@Override
	public String getName() {
		return "Console";
	}

	@Override
	public void initBus(EventManager em) {
		Plugin.super.initBus(em);
		em.listen(Event.EVENT_CLI_RESPONSE, args -> Platform.runLater(() -> showDetailedResponse(args)));
		em.listen(Event.EVENT_CLI_REQUEST_FOCUS, _ -> tfiInput.requestFocus());
		em.listen(Event.EVENT_CLI_ADD_PROPOSALS, data -> {
			logger.debug(() -> "Adding command proposals: " + Arrays.toString(data));
			Arrays.stream(data).forEach(t -> {
				switch (t) {
				case CommandNode cn -> tfiInput.addCommand(cn);
				case TreeNode<?> tn -> tfiInput.addCommand(tn.toCommandNode());
				default ->
					logger.warn(() -> "Received unexpected type for command proposal: " + t.getClass().getName());
				}
			});
		});
		em.listen(Event.EVENT_CLI_RESPONSE_COPY, _ -> Platform.runLater(this::copyResponseToClipboard));
	}

	private void copyResponseToClipboard() {
		var text = ic.getResponse();
		if (StringUtils.isNotBlank(text)) {
			lblInterpretation.setText("Copied");
			logger.debug(() -> "Updating clipboard with content: " + text);
			var content = new ClipboardContent();
			content.putString(text);
			Clipboard.getSystemClipboard().setContent(content);
		}
	}

	private void showDetailedResponse(Object[] args) {
		if (args != null && args.length >= 2) {
			if (args[0] instanceof String details && args[1] instanceof String response) {
				lblResponse.showFadingText(AnimatedLabel.decaytime(response), response);
				showInterpretation(details, response);
			} else if (args[0] instanceof List<?> details && args[1] instanceof List<?> response) {
				var detailsText = details.stream().filter(Text.class::isInstance).map(Text.class::cast)
						.map(Text::getText).collect(Collectors.joining());
				var responseText = response.stream().filter(Text.class::isInstance).map(Text.class::cast)
						.map(Text::getText).collect(Collectors.joining());
				lblResponse.showFadingText(AnimatedLabel.decaytime(responseText), responseText);
				showInterpretation(detailsText, responseText);
			}
		}
	}

	// The interpretation is hidden together with the response, which may flow for a
	// while
	private void showInterpretation(String details, String response) {
		if (response.isBlank()) {
			lblInterpretation.showFadingText(AnimatedLabel.decaytime(details), details);
		} else {
			lblInterpretation.showText(details);
		}
	}

	@SuppressWarnings("null")
	@Override
	public Optional<Node> getNode() throws IOException {
		var inputGrid = new GridPane();
		ic.bind(tfiInput.textProperty(), lblInterpretation, lblResponse);
		inputGrid.add(tfiInput, 1, 0);
		GridPane.setHgrow(inputGrid, Priority.ALWAYS);
		var colSide = new ColumnConstraints();
		colSide.setPercentWidth(22);
		var colCenter = new ColumnConstraints();
		colCenter.setPercentWidth(60);
		inputGrid.getColumnConstraints().addAll(colSide, colCenter, colSide);
		lblInterpretation.getStyleClass().add("interpretation-label");
		lblInterpretation.setMaxWidth(Double.MAX_VALUE);
		lblInterpretation.setAlignment(Pos.CENTER);
		lblInterpretation.setMinWidth(0);
		lblInterpretation.setClipEnabled(false);
		lblInterpretation.setAbbreviated(true);
		lblResponse.getStyleClass().add("response-label");
		lblResponse.setMaxWidth(Double.MAX_VALUE);
		lblResponse.setAlignment(Pos.CENTER);
		lblResponse.setMinWidth(0);
		lblResponse.setClipEnabled(false);
		lblResponse.setAbbreviated(true);
		lblResponse.setOnHiding(lblInterpretation::hideText);
		tfiInput.setOnSubmit(value -> {
			this.submitInput(value);
			tfiInput.clear();
			tfiInput.requestFocus();
		});
		var outerPane = new VBox(lblInterpretation, lblResponse, inputGrid);
		outerPane.getStyleClass().add("plugin-cli");
		return Optional.of(outerPane);
	}

	@Override
	public Optional<String> getStylesheet() {
		return Optional.of(getClass().getResource("/css/cli.css").toExternalForm());
	}

	@Override
	public Gravity getGravity() {
		return new Gravity(Position.BOTTOM);
	}

	@Override
	public void onHidden() {
		ic.cancel();
		lblInterpretation.setText(StringUtils.EMPTY);
		lblResponse.setText(StringUtils.EMPTY);
		tfiInput.setText(StringUtils.EMPTY);
	}

	@Override
	public void onShown() {
		tfiInput.requestFocus();
	}

	private void submitInput(String query) {
		if (query.startsWith(CcTextField.COMMAND_PREFIX)) {
			var trimmed = query.substring(1).trim();
			if (trimmed.isEmpty()) {
				return;
			}
			var split = trimmed.split("\\s+");
			Object[] payload = Arrays.copyOfRange(split, 1, split.length);
			eventManager.post(new Event(split[0], payload));
		} else {
			openWebSearch(query);
		}
	}

	private void openWebSearch(String query) {
		if (StringUtils.isBlank(query)) {
			return;
		}
		if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
			logger.warn(() -> "Opening the browser is not supported");
			return;
		}
		var searchUrl = settings.getString(SETTING_SEARCH_URL);
		BROWSER_EXECUTOR.execute(() -> {
			try {
				var url = String.format(searchUrl, URLEncoder.encode(query, StandardCharsets.UTF_8));
				Desktop.getDesktop().browse(new URI(url));
			} catch (IOException | URISyntaxException | IllegalFormatException e) {
				logger.warn(() -> "Unable to open browser", e);
			}
		});
	}

	@Override
	public Map<String, String> getSettingsContributions() {
		var properties = new HashMap<String, String>();
		properties.put(SETTING_QUERYDELAY, "50");
		properties.put(SETTING_SEARCH_URL, "https://www.google.com/search?q=%s");
		properties.put(SETTING_SUGGEST_URL, "https://ac.duckduckgo.com/ac/?q=%s&type=json");
		return properties;
	}

}
