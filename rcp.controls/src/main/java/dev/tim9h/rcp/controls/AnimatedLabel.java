package dev.tim9h.rcp.controls;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.Logger;

import com.google.inject.Inject;

import dev.tim9h.rcp.event.Event;
import dev.tim9h.rcp.event.EventManager;
import dev.tim9h.rcp.logging.InjectLogger;
import dev.tim9h.rcp.settings.Settings;
import javafx.animation.Animation;
import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.animation.TranslateTransition;
import javafx.application.Platform;
import javafx.geometry.VPos;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Pane;
import javafx.scene.shape.Rectangle;
import javafx.scene.text.Text;
import javafx.scene.text.TextAlignment;
import javafx.scene.text.TextFlow;
import javafx.util.Duration;

public class AnimatedLabel extends FlowPane {

	private static final String SETTINGS_ANIMATIONS_ENABLED = "core.ui.animations";

	public static final String SETTING_FADE_ANIMATION_DURATION = "ui.components.label.fade.duration";

	public static final String SETTING_TYPE_ANIMATION_INTERVAL = "ui.components.label.type.interval";

	public static final String SETTING_TEXT_ANIMATION_STYLE = "ui.components.label.animations";

	public static final String SETTING_FLOW_ENABLED = "core.ui.components.label.flow";

	private static final double TOOLTIP_MAX_WIDTH = 400;

	private static final Duration FLOW_START_DELAY = Duration.millis(1500);

	private static final Duration FLOW_END_DELAY = Duration.millis(2500);

	// pixels per millisecond
	private static final double FLOW_SPEED = 0.06;

	// rough average, only used to estimate the flow duration up front
	private static final double ESTIMATED_CHAR_WIDTH = 7;

	private static final String ANIMATION_TYPING = "type";

	private static final String ANIMATION_FADE = "fade";

	private final Settings settings;

	private Duration fadeDuration;

	private Duration typeInterval;

	private List<String> animationStyles;

	private final FadeTransition fadeIn;

	private final FadeTransition fadeOut;

	private final Timeline timeline;

	private final TextFlow textFlow;

	private final Rectangle clip;

	private final PauseTransition hideDelay;

	private final Tooltip tooltip;

	private String fullText;

	private boolean tooltipInstalled;

	private List<Object> tooltipState;

	private boolean animated = true;

	private boolean abbreviated;

	private Boolean flowEnabled;

	private final PauseTransition flowPause = new PauseTransition(FLOW_START_DELAY);

	private final PauseTransition flowEndPause = new PauseTransition(FLOW_END_DELAY);

	private final TranslateTransition flowScroll = new TranslateTransition();

	private final Pane flowViewport = new Pane();

	private final Rectangle flowClip = new Rectangle();

	private boolean flowing;

	private boolean flowCycleActive;

	private Runnable onHiding;

	private String targetText = StringUtils.EMPTY;

	private Runnable textShownCallback;

	@InjectLogger
	private Logger logger;

	@Inject
	public AnimatedLabel(Settings settings, EventManager eventManager) {
		this.settings = settings;
		getStyleClass().add("animated-label");
		eventManager.listen(Event.EVENT_SETTINGS_CHANGED, _ -> clearSettingsCache());

		fadeIn = new FadeTransition(getAnimationDuration(), this);
		fadeIn.setFromValue(0.0);
		fadeIn.setToValue(1.0);
		timeline = new Timeline();

		fadeOut = new FadeTransition(getAnimationDuration(), this);
		fadeOut.setFromValue(1.0);
		fadeOut.setToValue(0.0);

		hideDelay = new PauseTransition();
		hideDelay.setOnFinished(_ -> hideText());

		textFlow = new TextFlow();
		textFlow.setTextAlignment(TextAlignment.CENTER);
		getChildren().add(textFlow);

		clip = new Rectangle();
		setClip(clip);
		setMaxWidth(Double.MAX_VALUE);

		clip.heightProperty().bind(heightProperty());

		tooltip = new Tooltip();
		tooltip.getStyleClass().add("animated-label-tooltip");
		tooltip.setWrapText(true);
		tooltip.setMaxWidth(TOOLTIP_MAX_WIDTH);
		tooltip.setShowDelay(Duration.millis(300));
		tooltip.setHideDelay(Duration.ZERO);
		tooltip.setOnShowing(_ -> applyApplicationStyling());
		eventManager.listen(Event.EVENT_HIDDEN, _ -> Platform.runLater(() -> {
			tooltip.hide();
			stopFlow();
		}));
		widthProperty().addListener((_, _, _) -> updateTooltip());
		sceneProperty().addListener((_, _, scene) -> {
			if (scene == null) {
				tooltip.hide();
				stopFlow();
			}
		});

		flowPause.setOnFinished(_ -> startFlow());
		flowScroll.setInterpolator(Interpolator.LINEAR);
		flowScroll.setOnFinished(_ -> endFlow());
		flowEndPause.setOnFinished(_ -> hideAfterFlow());
		flowViewport.setClip(flowClip);

		setText(StringUtils.EMPTY);
	}

	// Popup windows do not inherit the stylesheets of the application scene
	private void applyApplicationStyling() {
		var scene = getScene();
		var tooltipScene = tooltip.getScene();
		if (scene == null || tooltipScene == null) {
			return;
		}
		tooltipScene.getStylesheets().setAll(scene.getStylesheets());
		var root = tooltipScene.getRoot();
		if (root != null && scene.getRoot() != null) {
			scene.getRoot().getStyleClass().stream().filter(c -> !root.getStyleClass().contains(c))
					.forEach(root.getStyleClass()::add);
		}
	}

	private void updateTooltip() {
		if (timeline.getStatus() == Animation.Status.RUNNING) {
			return;
		}
		var displayed = getText();
		if (displayed.isBlank()) {
			removeTooltip();
			return;
		}
		var availableWidth = getClip() == clip ? clip.getWidth() : getWidth();
		var scene = getScene();
		if (scene != null) {
			// the label may grow with its text, so also compare against the visible window
			var visibleWidth = scene.getWidth() - localToScene(0, 0).getX();
			availableWidth = availableWidth > 0 ? Math.min(availableWidth, visibleWidth) : visibleWidth;
		}
		var state = List.<Object>of(displayed, StringUtils.defaultString(fullText), availableWidth);
		if (state.equals(tooltipState)) {
			return;
		}
		tooltipState = state;
		var shortened = fullText != null && !fullText.equals(displayed);
		var overflowing = availableWidth > 0 && textFlow.prefWidth(-1) > availableWidth + 1;
		if (shortened || overflowing) {
			tooltip.setText(fullText != null ? fullText : displayed);
			Tooltip.install(this, tooltip);
			tooltipInstalled = true;
		} else {
			removeTooltip(false);
		}
	}

	private void removeTooltip() {
		removeTooltip(true);
	}

	private void removeTooltip(boolean resetState) {
		if (resetState) {
			tooltipState = null;
		}
		if (tooltipInstalled) {
			Tooltip.uninstall(this, tooltip);
			tooltip.hide();
			tooltipInstalled = false;
		}
	}

	private boolean isFlowAllowed() {
		if (flowEnabled == null) {
			try {
				flowEnabled = settings.getBoolean(SETTING_FLOW_ENABLED);
			} catch (NullPointerException _) {
				settings.addSetting(SETTING_FLOW_ENABLED, "true");
				flowEnabled = Boolean.TRUE;
			}
		}
		return flowEnabled.booleanValue() && animated && getScene() != null
				&& settings.getBoolean(SETTINGS_ANIMATIONS_ENABLED).booleanValue();
	}

	private void armFlow() {
		if (fullText != null && isFlowAllowed()) {
			flowPause.playFromStart();
		}
	}

	private void startFlow() {
		var source = textFlow.getChildren().isEmpty() ? null : (Text) textFlow.getChildren().get(0);
		if (fullText == null || source == null || getScene() == null) {
			return;
		}
		var width = textFlow.prefWidth(-1);
		var height = Math.max(textFlow.getHeight(), textFlow.prefHeight(width));

		var flowText = new Text(fullText);
		flowText.getStyleClass().addAll(source.getStyleClass());
		flowText.setTextOrigin(VPos.TOP);
		flowViewport.getChildren().setAll(flowText);
		flowViewport.setMinSize(width, height);
		flowViewport.setPrefSize(width, height);
		flowViewport.setMaxSize(width, height);
		flowClip.setWidth(width);
		flowClip.setHeight(height);
		getChildren().setAll(flowViewport);
		flowing = true;
		flowText.applyCss();

		var distance = flowText.getLayoutBounds().getWidth() - width;
		if (distance <= 0) {
			stopFlow();
			return;
		}
		flowText.setTranslateX(0);
		flowScroll.setNode(flowText);
		flowScroll.setFromX(0);
		flowScroll.setToX(-distance);
		flowScroll.setDuration(Duration.millis(distance / FLOW_SPEED));
		flowScroll.playFromStart();
	}

	private void endFlow() {
		flowEndPause.playFromStart();
	}

	private void hideAfterFlow() {
		notifyHiding();
		flowCycleActive = true;
		fadeOut.setOnFinished(_ -> {
			flowCycleActive = false;
			fullText = null;
			setText(StringUtils.EMPTY);
		});
		fadeOut.playFromStart();
	}

	private void stopFlow() {
		flowPause.stop();
		flowScroll.stop();
		flowEndPause.stop();
		if (flowCycleActive) {
			flowCycleActive = false;
			fadeOut.stop();
		}
		if (flowing) {
			flowing = false;
			getChildren().setAll(textFlow);
		}
	}

	private void clearSettingsCache() {
		flowEnabled = null;
		fadeDuration = null;
		typeInterval = null;
		animationStyles = null;
	}

	public void setClipWidth(double width) {
		clip.setWidth(width);

		// center the text
		textFlow.setMinWidth(width);
		setMinWidth(width);
	}

	/**
	 * Enables or disables clipping to the width set by
	 * {@link #setClipWidth(double)}. Disable it when the label should size itself
	 * instead of using a fixed width.
	 */
	public void setClipEnabled(boolean enabled) {
		setClip(enabled ? clip : null);
	}

	public void setTextAlignment(TextAlignment alignment) {
		textFlow.setTextAlignment(alignment);
	}

	private Duration getAnimationDuration() {
		if (fadeDuration == null) {
			try {
				fadeDuration = Duration.millis(settings.getDouble(SETTING_FADE_ANIMATION_DURATION).doubleValue());
			} catch (NullPointerException _) {
				settings.addSetting(SETTING_FADE_ANIMATION_DURATION, "500");
				return getAnimationDuration();
			}
		}
		return fadeDuration;
	}

	private Duration getTypeInterval() {
		if (typeInterval == null) {
			try {
				typeInterval = Duration.millis(settings.getDouble(SETTING_TYPE_ANIMATION_INTERVAL).doubleValue());
			} catch (NullPointerException _) {
				settings.addSetting(SETTING_TYPE_ANIMATION_INTERVAL, "10");
				return getTypeInterval();
			}
		}
		return typeInterval;
	}

	private List<String> getAnimationStyles() {
		if (animationStyles == null) {
			animationStyles = settings.getStringList(SETTING_TEXT_ANIMATION_STYLE);
			if (animationStyles.isEmpty()) {
				var allStyles = List.of(ANIMATION_FADE, ANIMATION_TYPING);
				settings.addSetting(SETTING_TEXT_ANIMATION_STYLE, allStyles);
				animationStyles = allStyles;
			}
		}
		return animationStyles;
	}

	/**
	 * Enables or disables the text animations (fade, typing). While disabled,
	 * {@link #showText(String)} replaces the text immediately. Disabling also
	 * finishes a running animation.
	 */
	public void setAnimated(boolean animated) {
		this.animated = animated;
		if (!animated) {
			stopFlow();
		}
		if (!animated && timeline.getStatus() == Animation.Status.RUNNING) {
			timeline.stop();
			setText(targetText);
			finishTextUpdate();
		}
		if (!animated) {
			fadeIn.stop();
			setOpacity(1);
		}
	}

	public void showText(String text) {
		show(text, null);
	}

	/**
	 * Shows text and invokes {@code onFinished} when that text is fully displayed.
	 * The callback follows the latest animated target if an animation is replaced.
	 */
	public void showText(String text, Runnable onFinished) {
		show(text, onFinished);
	}

	/**
	 * Enables abbreviating shown text to the width of the application (see
	 * {@link Settings#getCharWidth()}). The complete text is then offered in a
	 * tooltip.
	 */
	public void setAbbreviated(boolean abbreviated) {
		this.abbreviated = abbreviated;
	}

	private void show(String complete, Runnable onFinished) {
		hideDelay.stop();
		stopFlow();
		var text = abbreviated ? StringUtils.abbreviate(complete, Math.max(4, settings.getCharWidth())) : complete;
		fullText = text.equals(complete) ? null : complete;
		targetText = text;
		if (onFinished != null) {
			textShownCallback = onFinished;
		}
		if (getText().equals(text)) {
			timeline.stop();
			setText(text);
			finishTextUpdate();
			return;
		}

		// Cancel any pending hide and an existing fade-out.
		hideDelay.stop();
		fadeOut.stop();

		if (!animated || !settings.getBoolean(SETTINGS_ANIMATIONS_ENABLED).booleanValue()) {
			timeline.stop();
			setOpacity(1);
			setText(text);
			finishTextUpdate();
			return;
		}

		var styles = getAnimationStyles();

		if (styles.contains(ANIMATION_FADE) && getOpacity() < 1) {
			fadeIn.playFromStart();
		}

		if (styles.contains(ANIMATION_TYPING)) {
			typeText(text);
		} else {
			timeline.stop();
			setText(text);
			finishTextUpdate();
		}
	}

	private void finishTextUpdate() {
		updateTooltip();
		armFlow();
		var callback = textShownCallback;
		textShownCallback = null;
		if (callback != null) {
			callback.run();
		}
	}

	private void typeText(String text) {
		timeline.stop();
		timeline.getKeyFrames().clear();

		var visibleText = new StringBuilder(getText());
		var animationLength = Math.max(visibleText.length(), text.length());

		if (animationLength == 0) {
			setText(StringUtils.EMPTY);
			finishTextUpdate();
			return;
		}
		if (text.isBlank() || text.codePoints().allMatch(Character::isSpaceChar)) {
			timeline.setCycleCount(1);
			for (int i = 1; i <= visibleText.length(); i++) {
				var remainingText = visibleText.substring(0, visibleText.length() - i);
				timeline.getKeyFrames().add(new KeyFrame(getTypeInterval().multiply(i), _ -> setText(remainingText)));
			}
			timeline.setOnFinished(_ -> {
				setText(StringUtils.EMPTY);
				finishTextUpdate();
			});
			timeline.playFromStart();
			return;
		}

		int[] index = { 0 };

		timeline.getKeyFrames().add(new KeyFrame(getTypeInterval(), _ -> {
			var i = index[0];

			if (i < text.length()) {
				// Replace existing characters or append new ones.
				if (i < visibleText.length()) {
					visibleText.setCharAt(i, text.charAt(i));
				} else {
					visibleText.append(text.charAt(i));
				}
			} else if (visibleText.length() > text.length()) {
				// Remove leftover characters one at a time.
				visibleText.deleteCharAt(visibleText.length() - 1);
			}

			setText(visibleText.toString());
			index[0]++;
		}));

		timeline.setCycleCount(animationLength);
		timeline.setOnFinished(_ -> {
			setText(text);
			finishTextUpdate();
		});
		timeline.playFromStart();
	}

	public void showText(List<Text> texts) {
		showText(texts.toArray(new Text[0]));
	}

	public void showText(Text... texts) {
		var text = Arrays.stream(texts).map(node -> node.textProperty().get()).collect(Collectors.joining());
		showText(text);
	}

	public void setText(String text) {
		textFlow.getChildren().clear();
		var textnode = new Text(text);
		textnode.getStyleClass().add("text");
		textnode.getStyleClass().addAll(getStyleClass());
		textFlow.getChildren().add(textnode);
		stopFlow();
		removeTooltip();
	}

	public void setText(List<Text> texts) {
		setText(texts.toArray(new Text[0]));
	}

	public void setText(Text... texts) {
		Arrays.stream(texts).forEach(text -> {
			text.getStyleClass().add("text");
			text.getStyleClass().addAll(getStyleClass());
		});
		textFlow.getChildren().clear();
		textFlow.getChildren().addAll(texts);
		stopFlow();
		removeTooltip();
	}

	public String getText() {
		return textFlow.getChildren().stream().map(node -> ((Text) node).textProperty().get())
				.collect(Collectors.joining());
	}

	public void showFadingText(String text) {
		showFadingText(decaytime(text), text);
	}

	public void showFadingText(List<Text> texts) {
		showFadingText(texts.toArray(new Text[0]));
	}

	public void showFadingText(Text... texts) {
		var text = Arrays.stream(texts).map(node -> node.textProperty().get()).collect(Collectors.joining());
		showFadingText(decaytime(text), texts);
	}

	public static int decaytime(String text) {
		return 1500 + (text.length() * 100);
	}

	public void showFadingText(int decaytime, String text) {
		hideDelay.stop();

		showText(text);

		var extended = fullText != null ? decaytime(targetText) : decaytime;
		if (fullText != null && isFlowAllowed()) {
			var distance = (fullText.length() - targetText.length()) * ESTIMATED_CHAR_WIDTH;
			extended += (int) (FLOW_START_DELAY.toMillis() + distance / FLOW_SPEED + FLOW_END_DELAY.toMillis()
					+ getAnimationDuration().toMillis());
		}

		hideDelay.setDuration(Duration.millis(extended));
		hideDelay.playFromStart();
	}

	/**
	 * Invoked when the text starts to fade out, whether by decay or after flowing.
	 */
	public void setOnHiding(Runnable onHiding) {
		this.onHiding = onHiding;
	}

	private void notifyHiding() {
		if (onHiding != null) {
			onHiding.run();
		}
	}

	@SuppressWarnings("null")
	public void showFadingText(int decaytime, Text... texts) {
		var text = Arrays.stream(texts).map(Text::getText).collect(Collectors.joining());
		showFadingText(decaytime, text);
	}

	public void hideText() {
		if (getText().isBlank()) {
			return;
		}

		textShownCallback = null;
		fullText = null;
		notifyHiding();
		stopFlow();
		timeline.stop();
		fadeIn.stop();

		if (settings.getBoolean(SETTINGS_ANIMATIONS_ENABLED).booleanValue()) {
			fadeOut.setOnFinished(_ -> setText(StringUtils.EMPTY));
			fadeOut.playFromStart();
		} else {
			setText(StringUtils.EMPTY);
		}
	}

}
