import { callLiveSchema } from "@shared/liveVoice";

/**
 * Whether a call with the first mate is on in a window of this program
 * (docs/live-voice.md, "Audio"), read from the call's own state pushes as
 * they pass on their way to the window: the microphone is allowed while one
 * is on, as it is while dictation is on.
 */
class CallsHere {
  private readonly on = new Set<string>();

  heard(payload: unknown): void {
    const live = callLiveSchema.safeParse(payload);
    if (!live.success || live.data.kind !== "state") return;
    if (live.data.state === "ended") this.on.delete(live.data.callId);
    else this.on.add(live.data.callId);
  }

  get live(): boolean {
    return this.on.size > 0;
  }
}

export const callsHere = new CallsHere();
