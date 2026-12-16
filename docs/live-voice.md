# Live voice: a call with the first mate

A call is a spoken conversation with the first mate, like a phone call.
A hosted live voice model the person picked hears them and speaks, and the first mate's own turn does anything the app or the crew must do.
To the person the voice is the first mate: it speaks in the first person and never names a hand-off.
Dictation (`docs/architecture.md` §8) is unchanged and stays on this computer; a call is the one place speech leaves it, and only on the person's own provider account.

The call's look is not built here; it sits on `useCallStore` (`src/renderer/src/call/callController.ts`), which any control reads.
Nothing in the window starts a call yet: no key, no command and no control calls `startCall` until the call's look adds them, so a call never runs without something on screen saying so.

## Settings

Settings → Intelligence → Models ends with **Live voice** (`src/renderer/src/settings/LiveVoiceGroup.tsx`), beside Decisions.
It lists every live voice model this computer's sign-ins reach (`LiveVoiceModels.models`, `src/core/call/liveVoiceModels.ts`):

- **Grok Voice** (`grok-voice-latest`), while a Grok subscription sign-in is on and not known to be signed out. xAI's model list leaves it out, so the app lists it for every such sign-in.
- **Gemini live models**, from Google's own model list read with the Gemini key kept for Live voice: each model whose methods include `bidiGenerateContent` (`src/core/call/liveVoiceKeys.ts`).
  The list is read again when Settings asks for the group and when the key changes.

A pick is kept only after two things:

1. **Its source's approval screen.**
   The first pick from xAI or from Google opens a consent dialog naming what goes to the provider, what it costs and that nothing is sent until a call (`liveVoiceConsent`, `src/shared/liveVoice.ts`).
   Its version is `LIVE_VOICE_APPROVAL_VERSION`; a newer screen asks again before a call uses that source.
2. **One test call.**
   The model is sent fixed words (`TEST_CALL_WORDS`, `src/core/prompts/liveVoiceCall.ts`) and passes once it both spoke and called `work` within `TEST_CALL_MS`.
   A model that answered without both is marked as one that cannot call, and the earlier pick stays.
   A test call that ends or runs out with neither, and a provider closing the connection during setup, mark nothing: a quota close or an expired token reads the same way, so they say nothing about the model.

**Turn calls off** forgets the pick; approvals stay.

### The Gemini key

The key is a Secrets entry of its own (consumer `live-voice`, `docs/secrets.md`), added through a write-only dialog; nothing reads it back.
Secrets applies it to two requests to Google alone: the live model list, and a one-session token (`auth_tokens`) for each call and test call, which opens within two minutes and holds for at most thirty.
The session itself carries only that token, so the key never reaches the call or its address.

## A call

`inf:call:start` opens a call for the window that asks (`Calls`, `src/core/call/calls.ts`); one call at a time.
Its pushes, `inf:call:live`, go to that window alone: state (`connecting`, `live`, `ended` with why), the voice's audio, a cut when the person talks over it, words heard and said, and how many requests are still working.
It ends when the person hangs up (`endCall`), the window goes, the provider closes it, or it fails; while a call is on the dictation key does nothing else and the ambient music hushes.

### What the voice is told

The voice opens with the served call instructions and one tool, `work` (`src/core/prompts/liveVoiceCall.ts`): it is the first mate, answers small talk and what the card in front says straight away, and calls `work` with the person's own words for anything to do, change or look up.
While work runs it says a short first-person acknowledgement, and it says a result as its own.

### The card in front

The window names the card in front at the start and whenever it changes (`inf:call:card`); the voice gets its title, words and choices (`cardNote`).
Grok reads no conversation item as context, so the card rides the session's instructions; Gemini gets it as a note in the conversation that asks no reply.

### The bridge

Each `work` call goes to the first mate's real turn loop (`FirstmateAgent.converse`) as a message marked spoken, with the card in front as its visible card.
A spoken message is saved like a typed one, with `captain_asks.spoken = 1`, and the first mate's wake carries a note that it was spoken: it answers every spoken message since its last reply in one or two short sentences for the ear, puts anything longer and any choice on a card, and asks on a card for an action that needs the person's own typed words (`SPOKEN_ON_A_CALL_NOTE`, `src/core/orchestrator/wakes.ts`).
A spoken message keeps no captain text (`captainAskText`), so the correction detector and a retry never read it as typed input, and its authority is marked spoken (`ActionAuthority.spoken`), so a direction cannot cite it as heard from `turn` (docs/knowledge.md, "Heard from the captain").
It still passes the holds an ask passes, such as the card-question hold, and the actions that need the person's own typed words and every merge stay on cards.

`CallBridge` (`src/core/call/callBridge.ts`) matches the first mate's replies to the voice's requests:

- A reply answers every open request whose message opened no later than the message it answers; the newest of them is spoken, and the rest are added without a reply of their own, so the voice speaks once.
- A request whose message never opened is answered at once with the failed result.
- A request still open after `WORK_WAIT_MS` is answered with the slow result, which says the answer will come in the conversation, where the first mate's later reply lands.
- A failed first mate turn answers every open request with the failed result.

`src/core/call/callBridge.test.ts` checks this over every order of two requests and their replies, failures and waits up to five events.

### Audio

The window captures with Chromium's echo cancellation, noise suppression and gain control on, at 16 kHz mono, in pieces of about 100 ms (`CallCapture`, `src/renderer/src/call/callAudio.ts`), and plays the voice at 24 kHz in the same window, so the echo canceller hears what it plays.
Audio is only ever in memory: nothing writes it to disk (D-13).
The main process allows the window's microphone during a call even with dictation off (`src/main/callsHere.ts`).

## The record and usage

The person's spoken words reach the record as the messages the first mate answers, marked spoken; the first mate's replies are its own replies.
The provider's transcript of the call stays in the window's memory for captions and goes with it.
A call's tokens land in usage with the task id `live-voice-call`, and a test call's with `live-voice-check`, on the Grok account or as Google's model, so both count as other work (`docs/usage.md`).
Usage holds only what the provider reports: a call's minutes are not recorded, and a provider that reports no tokens, as Grok Voice does, leaves nothing in usage.

## Stand-ins

`GrokVoiceStandIn` (`src/core/call/grokVoiceStandIn.ts`) answers xAI's realtime protocol for tests and journeys: it accepts the session, answers typed words by calling `work` and speaking, and speaks each work result it is asked to reply to.
`INFINITARY_LIVE_VOICE_GROK_URL` and `INFINITARY_LIVE_VOICE_GEMINI_URL` (`src/core/standIns.ts`) point a development run or a journey at a stand-in; the hermetic launcher points both at a closed port, so no journey reaches xAI or Google.
A stand-in proves what the app sends and does, never what a real voice model says.
