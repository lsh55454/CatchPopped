# CatchPopped

Ideas pop up while walking, showering, or falling asleep — and they disappear just as fast.
CatchPopped lets you **say an idea out loud** and turns it into **a one-page document**, entirely **on the phone**.

Team **Mochigalbi Brown** — Seunghyeon Lee, Myeonghak Lee

Writing code lines is assisted by Claude Code.

## What you will see

```
"Hi Bixby, open CatchPopped"  →  recording starts  →  speak  →  Save
   → denoise → transcribe (Whisper) → document + folder (Gemma)  →  list
```

- **No typing.** Opening the app with Bixby goes straight to recording.
- **Offline.** Speech recognition and writing run on the phone; nothing is sent anywhere.
- **Short notes add up.** Notes are sorted into topic folders; a folder can be combined into one document.
- **Tackle points.** Each document ends with the weak spots of the idea.

## Demo walkthrough

1. **Open with Bixby**: "Hi Bixby, open CatchPopped" (unlock if asked). The record screen opens and recording starts.
   Opening from the app icon shows the list instead.
2. **Speak in English**, then tap **Save**. The idea appears in the list as *processing*; a "Processing ideas" notification stays while it works. You can leave the app or turn off the screen.
3. **Wait for the result**: transcription takes about three times the recording length on a Galaxy S21, then the document is written.
4. **Open the idea**:
   - **Document** tab (bottom): the generated one-page document, with the model and time taken.
   - **Transcript** tab: what Whisper heard, with the engine, input (denoised) and time taken.
   - **⋯ menu**: play the original or denoised recording, retranscribe, rewrite, edit, move to another folder, delete.
5. **Combine short notes**: in the list, each folder has **Combine**; it writes one document from all notes in that folder. **⋯ → Combine all into one document** uses every note.
6. **Other ways in**:
   - Long-press the app icon → **Record**.
   - Quick settings tile **CatchPopped record** (add it from the quick panel's edit screen).
   - **⋯ → Import audio file** to process an existing recording (wav, m4a, mp3, …).

Document format: `# Title`, One-liner, Problem, Idea, How, Impact, Next steps, Tackle points.

## Setup

### Build

whisper.cpp is a git submodule in `third_party/whisper.cpp`. Clone with it:

```
git clone --recurse-submodules --shallow-submodules <repository URL>
```

Already cloned, or after a pull that moved the submodule:

```
git submodule update --init --depth 1
```

If the shallow fetch fails, run it without `--depth 1`.

Requirements: Android Studio with **NDK 30.0.16248370** and **CMake 4.1.2** (Settings → Android SDK → SDK Tools).
Open the project and run the `app` configuration on an arm64 phone. The first build compiles whisper.cpp and takes a few minutes.

### Models

Model files are not in the repository. Download them to the phone's Download folder, then in the app open **⋯ → Settings** and use **+ Import**:

- Whisper: `ggml-large-v3-turbo-q5_0.bin` ([ggerganov/whisper.cpp](https://huggingface.co/ggerganov/whisper.cpp))
- Document: `Gemma3-1B-IT_multi-prefill-seq_q4_ekv2048.task` ([litert-community/Gemma3-1B-IT](https://huggingface.co/litert-community/Gemma3-1B-IT), license agreement required)

### Test recordings without speaking

Copy an audio file into the app's `files/inbox` folder with Android Studio's **Device Explorer**
(`data/data/com.mochigalbi.catchpopped/files/inbox`), then bring the app to the front. Each file is imported and processed like a new recording.

## More

- [Implementation notes](docs/IMPLEMENTATION.md): design decisions, status, problems solved
