package fischertechnik_gateway.message;

import fischertechnik_gateway.machines.Machine;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.regex.Pattern;

/**
 * Captures all information about the current status of a Command
 */
public class CommandStatus<MachineType extends Machine, CommandType extends Command> {
  private static final String DONE = "DONE";

  private final MachineType machine;
  private final CommandType command;
  private final CompletableFuture<Void> completion = new CompletableFuture<>();
  private volatile String status;

  public CommandStatus(MachineType machine, CommandType command, String status) {
    this.machine = machine;
    this.command = command;
    setStatus(status);
  }

  public String getStatus() {
    return status;
  }

  public final void setStatus(String status) {
    this.status = status;
    if (DONE.equals(status)) {
      completion.complete(null);
    } else if ("ABORTED_ERROR".equals(status) || "ABORTED_TIMEOUT".equals(status) || "INTERRUPTED".equals(status)) {
      completion.completeExceptionally(new IllegalStateException(status));
    }
  }

  /**
   * Returns a future that completes when the command reports {@code DONE} and
   * completes exceptionally when the controller aborts or interrupts the command.
   * Cancelling or completing the returned future only affects that caller's future.
   * Non-async continuations may run on the thread that delivers command feedback.
   */
  public CompletableFuture<Void> async() {
    return completion.copy();
  }

  public CommandType getCommand() {
    return command;
  }

  public MachineType getMachine() {
    return machine;
  }

  public void waitForStatus(Pattern target) throws InterruptedException {
    while (!target.matcher(status).matches()){
      Thread.sleep(1L);
    }
  }

  public void waitForDone() throws InterruptedException {
    try {
      completion.get();
    } catch (ExecutionException e) {
      throw new IllegalStateException(e.getCause().getMessage(), e.getCause());
    }
  }
}
