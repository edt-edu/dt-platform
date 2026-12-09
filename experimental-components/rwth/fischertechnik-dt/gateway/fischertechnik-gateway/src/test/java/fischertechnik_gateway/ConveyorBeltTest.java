package fischertechnik_gateway;

import de.monticore.symboltable.serialization.JsonParser;
import de.monticore.symboltable.serialization.json.JsonElement;
import de.monticore.symboltable.serialization.json.JsonObject;
import fischertechnik_gateway.machines.conveyorBelt.ConveyorBelt;
import fischertechnik_gateway.message.Command;
import fischertechnik_gateway.message.CommandStatus;
import fischertechnik_gateway.notifications.Notification;
import fischertechnik_gateway.util.Direction;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ConveyorBeltTest {
  private static final String TOPIC = "Conveyor01";
  private final List<Command> sentCommands = new ArrayList<>();
  private final ConveyorBelt conveyorBelt = new ConveyorBelt(TOPIC, sentCommands::add);

  @Test
  public void moveOutSendsDirection() {
    for (Direction direction : Direction.values()) {
      var parameters = assertSent(conveyorBelt.moveOut(direction), "MOVE_OUT", 1);
      assertDirection(direction, parameters.get(0));
    }
  }

  @Test
  public void moveNbStepsSendsStepCountAndDirection() {
    var forward = assertSent(conveyorBelt.moveNbSteps(1, Direction.FORWARD), "MOVE_NB_STEPS", 2);
    assertEquals(1, assertParameterType(forward.get(0), "NUMBERNATURAL").getIntegerMember("number"));
    assertDirection(Direction.FORWARD, forward.get(1));

    var backward = assertSent(conveyorBelt.moveNbSteps(2, Direction.BACKWARD), "MOVE_NB_STEPS", 2);
    assertEquals(2, assertParameterType(backward.get(0), "NUMBERNATURAL").getIntegerMember("number"));
    assertDirection(Direction.BACKWARD, backward.get(1));
  }

  @Test
  public void moveToSensorSendsDirection() {
    for (Direction direction : Direction.values()) {
      var parameters = assertSent(conveyorBelt.moveToSensor(direction), "MOVE_TO_SENSOR", 1);
      assertDirection(direction, parameters.get(0));
    }
  }

  @Test
  public void stopSendsNoParameters() {
    assertSent(conveyorBelt.stop(), "STOP", 0);
  }

  @Test
  public void feedbackCompletesOnlyTheMatchingCommand() {
    var first = conveyorBelt.moveOut(Direction.FORWARD);
    var second = conveyorBelt.stop();
    int firstId = first.getCommand().getOutputId();
    int secondId = second.getCommand().getOutputId();
    assertNotEquals(firstId, secondId);

    var firstCompletion = first.async();
    var secondCompletion = second.async();
    var cancelled = first.async();
    assertTrue(cancelled.cancel(false));

    assertTrue(receiveFeedback(firstId, "MUST_CONTINUE"));
    assertFalse(firstCompletion.isDone());
    assertFalse(secondCompletion.isDone());

    assertTrue(receiveFeedback(secondId, "DONE"));
    assertEquals("DONE", second.getStatus());
    assertTrue(secondCompletion.isDone());
    assertFalse(firstCompletion.isDone());

    assertTrue(receiveFeedback(firstId, "DONE"));
    assertTrue(firstCompletion.isDone());
    assertTrue(first.async().isDone());
    assertTrue(cancelled.isCancelled());
    assertTimeoutPreemptively(Duration.ofSeconds(1), first::waitForDone);
  }

  @Test
  public void terminalFailureFeedbackCompletesFutureExceptionally() {
    for (String failureStatus : List.of("ABORTED_ERROR", "ABORTED_TIMEOUT", "INTERRUPTED")) {
      var command = conveyorBelt.moveOut(Direction.FORWARD);
      var completion = command.async();
      int commandId = command.getCommand().getOutputId();
      assertTrue(receiveFeedback(commandId, failureStatus));
      assertEquals(failureStatus, command.getStatus());
      assertTrue(command.async().isCompletedExceptionally());

      var failure = assertThrows(ExecutionException.class, () -> completion.get(1, TimeUnit.SECONDS));
      assertEquals(failureStatus, failure.getCause().getMessage());
      assertTimeoutPreemptively(Duration.ofSeconds(1), () -> {
        var blockingFailure = assertThrows(IllegalStateException.class, command::waitForDone);
        assertSame(failure.getCause(), blockingFailure.getCause());
      });
    }
  }

  private List<JsonElement> assertSent(CommandStatus<ConveyorBelt, ?> status, String name, int parameterCount) {
    assertEquals(1, sentCommands.size());
    Command sent = sentCommands.remove(0);
    assertSame(sent, status.getCommand());
    assertSame(conveyorBelt, status.getMachine());
    assertEquals("RUNNING", status.getStatus());

    JsonObject payload = JsonParser.parseJsonObject(sent.toJson().toString());
    assertEquals(TOPIC, payload.getStringMember("topicName"));
    JsonObject message = payload.getObjectMember("message");
    assertEquals("COMMAND", message.getStringMember("jsonType"));
    assertEquals("CONVEYOR", message.getStringMember("type"));
    assertEquals(name, message.getStringMember("name"));
    assertEquals(sent.getOutputId(), message.getIntegerMember("outputId"));
    List<JsonElement> parameters = message.getArrayMember("parameters");
    assertEquals(parameterCount, parameters.size());
    return parameters;
  }

  private static void assertDirection(Direction direction, JsonElement parameter) {
    assertEquals(direction.name(), assertParameterType(parameter, "DIRECTION").getStringMember("direction"));
  }

  private static JsonObject assertParameterType(JsonElement parameter, String type) {
    JsonObject object = parameter.getAsJsonObject();
    assertEquals(type, object.getStringMember("passableType"));
    return object.getObjectMember("passable");
  }

  private boolean receiveFeedback(int commandId, String status) {
    String payload = String.format(
        "{\"message\":{\"jsonType\":\"COMMAND_FEEDBACK\",\"status\":\"%s\",\"info\":\"\",\"commandId\":%d}}",
        status, commandId);
    Notification feedback = Notification.fromJson(JsonParser.parseJsonObject(payload));
    return conveyorBelt.updateCommandStatus(feedback.asCommandFeedback());
  }
}
