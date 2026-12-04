"""Generates ml/scream_detector.ipynb (run: python make_notebook.py <output path>)."""
import json
import sys

cells = []


def md(text):
    cells.append(("markdown", text.strip("\n")))


def code(text):
    cells.append(("code", text.strip("\n")))


md(r"""
# SafeCircle: scream detector (Phase 2, step 1)

**Goal:** train our own *distress-scream* classifier on top of Google's pre-trained **YAMNet**, and measure
whether it beats the rule the app uses today ("YAMNet says Screaming/Shout/... with score ≥ 0.35").

**How it works (transfer learning):**
1. YAMNet turns each ~1 s of audio into **1024 numbers** (an *embedding*) that describe the sound.
2. We train a **small neural network (our part)** that reads those 1024 numbers and answers: *distress scream or not?*
3. We compare our model and the old rule **on the same held-out test clips**.
4. We export one `.tflite` file: audio in → YAMNet's 521 scores **and** our scream score out.

**Honesty note for interviews:** YAMNet itself is Google's model and stays frozen. What *we* built is the dataset,
the classifier head, the evaluation and the on-device integration.

**How to run:** click each cell and press **Shift + Enter**, top to bottom. Read the output before moving on.
No GPU is needed (Runtime → Change runtime type → CPU is fine).
""")

md(r"""
## 0. Setup
Installs the libraries and downloads YAMNet's official source code and weights.
We use the official code (not TF Hub) because it has a *TFLite-compatible* mode, which we need for the phone.
""")

code(r"""
import os
os.environ["TF_USE_LEGACY_KERAS"] = "1"  # YAMNet's code is written for Keras 2 (tf_keras)

import importlib.metadata as md
try:
    tf_version = md.version("tensorflow")
except md.PackageNotFoundError:
    !pip -q install tensorflow
    tf_version = md.version("tensorflow")
tf_minor = ".".join(tf_version.split(".")[:2])
!pip -q install "tf_keras=={tf_minor}.*" kagglehub librosa

YAMNET_SRC = "https://raw.githubusercontent.com/tensorflow/models/master/research/audioset/yamnet/"
for f in ["yamnet.py", "params.py", "features.py", "yamnet_class_map.csv"]:
    !wget -q -nc {YAMNET_SRC}{f}
!wget -q -nc https://storage.googleapis.com/audioset/yamnet.h5

import random
import numpy as np
import tensorflow as tf
import params as yamnet_params
import yamnet as yamnet_lib

SEED = 42
random.seed(SEED); np.random.seed(SEED); tf.random.set_seed(SEED)
print("TensorFlow", tf.__version__, "| Keras module:", tf.keras.__name__, "(should contain tf_keras)")
""")

code(r"""
# Build YAMNet in TFLite-compatible mode and load Google's pre-trained weights.
params = yamnet_params.Params(tflite_compatible=True)
yamnet_model = yamnet_lib.yamnet_frames_model(params)
yamnet_model.load_weights("yamnet.h5")
yamnet_model.trainable = False
class_names = list(yamnet_lib.class_names("yamnet_class_map.csv"))

SR = 16000          # YAMNet expects 16 kHz mono audio
HOP = 7680          # one YAMNet frame every 0.48 s
WIN = 15600         # samples the phone feeds per inference (0.975 s) = exactly one frame

@tf.function(input_signature=[tf.TensorSpec([None], tf.float32)])
def run_yamnet(wav):
    scores, embeddings, _ = yamnet_model(wav, training=False)
    return scores, embeddings

s, e = run_yamnet(np.zeros(WIN, np.float32))
print("scores", s.shape, "embeddings", e.shape, "| classes:", len(class_names))
""")

md(r"""
### The baseline = what the app does today
`ScreamDetector.kt` fires on these YAMNet labels when one is in the top 5 with score ≥ 0.35, and needs
2 hits within 4 consecutive frames. We copy that rule exactly so the comparison is fair.
We only use the **vocal** labels here (glass/gunshot are a different problem and stay with YAMNet in the app).
""")

code(r"""
VOCAL_DANGER = ["Screaming", "Shout", "Yell", "Crying, sobbing", "Wail, moan", "Whimper"]
missing = [l for l in VOCAL_DANGER if l not in class_names]
assert not missing, f"Labels not found in YAMNet: {missing}"
DANGER_IDX = np.array([class_names.index(l) for l in VOCAL_DANGER])
BASELINE_MIN_SCORE = 0.35
WINDOW, REQUIRED_HITS = 4, 2   # same smoothing as the app

def baseline_frame(scores):
    # returns (hit: bool[frames], score: float[frames]) for YAMNet's own scream decision
    top5 = np.argsort(-scores, axis=1)[:, :5]
    danger = scores[:, DANGER_IDX]
    in_top5 = np.isin(top5, DANGER_IDX)
    hit = np.array([any(scores[i, j] >= BASELINE_MIN_SCORE for j in top5[i][in_top5[i]])
                    for i in range(len(scores))])
    return hit, danger.max(axis=1)
""")

md(r"""
## 1. Data
* **Positives + negatives:** Kaggle *Human Screaming Detection Dataset* (folders `Screaming` / `NotScreaming`).
* **Hard negatives:** ESC-50: 2,000 everyday sounds (laughing, crying baby, siren, dogs, fireworks, …).
  These are the sounds that cause false alarms in real life. (ESC-50 license: CC BY-NC, OK for a non-commercial student project.)

If the Kaggle download asks for a login: on kaggle.com go to *Settings → API → Create New Token*,
then run `kagglehub.login()` in a new cell and paste the username and key.
""")

code(r"""
import hashlib
from collections import Counter
from pathlib import Path
import pandas as pd
import kagglehub

kaggle_dir = Path(kagglehub.dataset_download("whats2000/human-screaming-detection-dataset"))
AUDIO_EXT = {".wav", ".mp3", ".ogg", ".flac", ".m4a"}

def label_from_path(rel_path):
    # label from the folder name (path relative to the dataset, so the dataset's own name is ignored)
    parts = [p.lower().replace("_", "").replace(" ", "").replace("-", "") for p in rel_path.parts[:-1]]
    if any(p.startswith("not") and "scream" in p for p in parts): return 0
    if any("scream" in p for p in parts): return 1
    return None

rows, seen_hashes, dupes, unlabelled = [], set(), 0, 0
for p in sorted(kaggle_dir.rglob("*")):
    if p.suffix.lower() not in AUDIO_EXT: continue
    rel = p.relative_to(kaggle_dir)
    lab = label_from_path(rel)
    if lab is None: unlabelled += 1; continue
    h = hashlib.md5(p.read_bytes()).hexdigest()
    if h in seen_hashes: dupes += 1; continue      # identical files would leak between train and test
    seen_hashes.add(h)
    rows.append(dict(path=str(p), label=lab, source="kaggle", category="scream" if lab else "kaggle_not_scream"))

print("Folders:", Counter(str(Path(r["path"]).relative_to(kaggle_dir).parent) for r in rows))
print(f"Kaggle files used: {len(rows)} | duplicates removed: {dupes} | unlabelled skipped: {unlabelled}")
""")

code(r"""
if not Path("ESC-50-master").exists():
    !wget -q https://github.com/karolpiczak/ESC-50/archive/refs/heads/master.zip -O esc50.zip
    !unzip -q esc50.zip
esc = pd.read_csv("ESC-50-master/meta/esc50.csv")
for r in esc.itertuples():
    rows.append(dict(path=f"ESC-50-master/audio/{r.filename}", label=0, source="esc50", category=r.category))

files = pd.DataFrame(rows)
print(files.groupby(["source", "label"]).size())
""")

md(r"""
### More hard negatives: children playing + street music (UrbanSound8K)
Experiment 1 (without these) showed most false alarms were **crowds, kids and laughter**: loud, high-pitched
human voices. So we add ~2,000 clips of exactly those sounds.
UrbanSound8K cut long recordings into 4 s slices, so all slices of one recording (`fsID`) are put in the
**same** split, otherwise near-identical audio would leak from train into test.
""")

code(r"""
us_dir = Path(kagglehub.dataset_download("chrisfilo/urbansound8k"))
meta = pd.read_csv(next(us_dir.rglob("UrbanSound8K.csv")))
meta = meta[meta["class"].isin(["children_playing", "street_music"])]
wav_by_name = {p.name: p for p in us_dir.rglob("*.wav")}

def split_for(recording_id):   # deterministic 70/15/15 split per recording
    r = int(hashlib.md5(str(recording_id).encode()).hexdigest(), 16) % 100
    return "train" if r < 70 else ("val" if r < 85 else "test")

us_rows = [dict(path=str(wav_by_name[r["slice_file_name"]]), label=0, source="urbansound",
                category=r["class"], split=split_for(r["fsID"]))
           for _, r in meta.iterrows() if r["slice_file_name"] in wav_by_name]
files = pd.concat([files, pd.DataFrame(us_rows)], ignore_index=True)
print(files.groupby(["source", "label"]).size())
""")

md(r"""
## 2. Split by *file* (no leakage)
Every audio file is cut into many ~1 s frames. All frames of one file go to the **same** split.
If frames of one scream were in both train and test, the test score would be fake-good.
70 % train / 15 % validation (to pick the threshold) / 15 % test (touched once, at the end).
""")

code(r"""
from sklearn.model_selection import train_test_split

todo = files[files["split"].isna()]          # UrbanSound files already have a split (by recording)
strata = todo["source"] + "_" + todo["label"].astype(str)
train_f, rest_f = train_test_split(todo, test_size=0.30, stratify=strata, random_state=SEED)
val_f, test_f = train_test_split(rest_f, test_size=0.50, stratify=strata[rest_f.index], random_state=SEED)
files.loc[train_f.index, "split"] = "train"
files.loc[val_f.index, "split"] = "val"
files.loc[test_f.index, "split"] = "test"
print(files.groupby(["split", "label"]).size().unstack())
""")

md(r"""
## 3. Extract YAMNet embeddings
Runs YAMNet once over every file (≈10–20 min on CPU, a progress bar is shown). We keep, per frame:
the 1024-number embedding, the baseline decision, and the loudness (to drop silent frames from training).
If the runtime disconnects later, you only need to re-run from here.
""")

code(r"""
import librosa
from tqdm.auto import tqdm

MAX_SECONDS = 30
SILENCE_RMS = 0.01

def load_wav(path):
    wav, _ = librosa.load(path, sr=SR, mono=True, duration=MAX_SECONDS)
    return wav.astype(np.float32)

def frame_rms(wav, n):
    out = []
    for i in range(n):
        seg = wav[i * HOP: i * HOP + WIN]
        out.append(float(np.sqrt(np.mean(seg ** 2))) if len(seg) else 0.0)
    return np.array(out)

emb_list, frame_rows, failed = [], [], []
for file_id, r in tqdm(list(files.iterrows())):
    try:
        wav = load_wav(r.path)
        scores, emb = (t.numpy() for t in run_yamnet(wav))
    except Exception as ex:
        failed.append((r.path, str(ex))); continue
    b_hit, b_score = baseline_frame(scores)
    rms = frame_rms(wav, len(emb))
    for i in range(len(emb)):
        frame_rows.append((file_id, i, b_hit[i], b_score[i], rms[i]))
    emb_list.append(emb)

X = np.concatenate(emb_list).astype(np.float32)
frames = pd.DataFrame(frame_rows, columns=["file_id", "frame", "base_hit", "base_score", "rms"])
frames = frames.join(files[["label", "split", "source", "category"]], on="file_id")
np.save("embeddings.npy", X); frames.to_csv("frames.csv", index=False)
print("frames:", len(frames), "| failed files:", len(failed))
if failed: print(failed[:5])
""")

md(r"""
## 4. Train our classifier (the part we built)
A small network: 1024 → 256 → 1. Silent frames are left out of training (a quiet gap inside a
"scream" file is not a scream). Classes are re-weighted because the data is unbalanced.
""")

code(r"""
from tensorflow.keras import layers

def subset(split, drop_silence):
    m = frames["split"].eq(split)
    if drop_silence: m &= frames["rms"].ge(SILENCE_RMS)
    return X[m.values], frames.loc[m, "label"].values

X_tr, y_tr = subset("train", True)
X_va, y_va = subset("val", True)
pos = y_tr.mean()
class_weight = {0: 0.5 / (1 - pos), 1: 0.5 / pos}
print(f"train frames {len(y_tr)} ({pos:.0%} scream) | val frames {len(y_va)}")

head = tf.keras.Sequential([
    layers.Input(shape=(1024,), name="embedding"),
    layers.Dense(256, activation="relu"),
    layers.Dropout(0.3),
    layers.Dense(1, activation="sigmoid", name="scream"),
], name="scream_head")
head.compile(optimizer=tf.keras.optimizers.Adam(1e-3), loss="binary_crossentropy",
             metrics=[tf.keras.metrics.AUC(curve="PR", name="pr_auc")])
history = head.fit(X_tr, y_tr, validation_data=(X_va, y_va), epochs=50, batch_size=256,
                   class_weight=class_weight, verbose=2,
                   callbacks=[tf.keras.callbacks.EarlyStopping(patience=5, restore_best_weights=True)])
frames["our_score"] = head.predict(X, batch_size=1024, verbose=0).ravel()
""")

md(r"""
## 5. Evaluate per clip, like the phone does
A clip "raises an alarm" if any 4 consecutive frames contain ≥ 2 hits (the app's rule).
We pick our model's threshold on **validation** (best F1), then report on **test** for both models.
* **Precision:** when it alarms, how often is it a real scream? (low = annoying false alarms)
* **Recall:** of the real screams, how many did it catch? (low = missed emergencies)
""")

code(r"""
from sklearn.metrics import precision_recall_fscore_support, confusion_matrix

def clip_alarm(hits):
    hits = np.asarray(hits, int)
    w, need = min(WINDOW, len(hits)), min(REQUIRED_HITS, len(hits))
    return any(hits[i:i + w].sum() >= need for i in range(len(hits) - w + 1))

def clip_predictions(split, frame_hit):
    f = frames[frames["split"].eq(split)].assign(hit=frame_hit[frames["split"].eq(split).values])
    g = f.groupby("file_id")
    return g["label"].first().values, g["hit"].apply(clip_alarm).values.astype(int), g["category"].first().values

def report(name, y, p):
    pr, rc, f1, _ = precision_recall_fscore_support(y, p, average="binary", zero_division=0)
    tn, fp, fn, tp = confusion_matrix(y, p, labels=[0, 1]).ravel()
    return dict(model=name, precision=round(pr, 3), recall=round(rc, 3), f1=round(f1, 3),
                false_alarms=f"{fp}/{fp + tn}", missed_screams=f"{fn}/{fn + tp}")

# Threshold trade-off, on VALIDATION only (the test set is the final exam: never tune on it).
rows = []
for t in [0.50, 0.80, 0.90, 0.93, 0.95, 0.97, 0.98, 0.99]:
    yv, pv, _ = clip_predictions("val", frames["our_score"].values >= t)
    rows.append(report(f"threshold {t}", yv, pv))
yv, pv, _ = clip_predictions("val", frames["base_hit"].values)
rows.append(report("YAMNet rule (today)", yv, pv))
print("Validation set:"); display(pd.DataFrame(rows))

# Product decision: pick the threshold from the table above (None = best F1).
# 0.93: favour recall. A missed scream is far costlier than a false alarm, and the
# app's 10 s cancel countdown makes a false alarm cheap (one tap).
CHOSEN_THRESHOLD = 0.93
if CHOSEN_THRESHOLD is None:
    f1s = {t: precision_recall_fscore_support(*clip_predictions("val", frames["our_score"].values >= t)[:2],
                                              average="binary", zero_division=0)[2]
           for t in np.round(np.arange(0.05, 0.995, 0.01), 2)}
    best_t = float(max(f1s, key=f1s.get))
else:
    best_t = CHOSEN_THRESHOLD
print(f"Threshold used on the test set: {best_t:.2f}")

y, p_base, cats = clip_predictions("test", frames["base_hit"].values)
_, p_ours, _ = clip_predictions("test", frames["our_score"].values >= best_t)
results = pd.DataFrame([report("YAMNet rule (today)", y, p_base), report("Our model", y, p_ours)])
display(results)

neg = y == 0
fa = pd.DataFrame({"category": cats[neg], "YAMNet rule": p_base[neg], "Our model": p_ours[neg]})
fa = fa.groupby("category").sum()
print("False alarms on the test set, by kind of sound (only rows with any):")
display(fa[fa.sum(axis=1) > 0].sort_values("YAMNet rule", ascending=False))
""")

code(r"""
# Frame-level precision-recall curves: a threshold-free comparison (good slide for interviews).
import matplotlib.pyplot as plt
from sklearn.metrics import precision_recall_curve, average_precision_score

t = frames["split"].eq("test").values
for name, col in [("YAMNet rule score", "base_score"), ("Our model", "our_score")]:
    pr, rc, _ = precision_recall_curve(frames.loc[t, "label"], frames.loc[t, col])
    ap = average_precision_score(frames.loc[t, "label"], frames.loc[t, col])
    plt.plot(rc, pr, label=f"{name} (AP = {ap:.3f})")
plt.xlabel("Recall"); plt.ylabel("Precision"); plt.title("Scream detection, test frames")
plt.legend(); plt.grid(alpha=0.3); plt.savefig("pr_curve.png", dpi=150, bbox_inches="tight"); plt.show()
""")

md(r"""
## 6. (Optional, recommended) Test on **your own** recordings
Public datasets are not your phone's microphone. Record short clips on your phone (scream/shout for help,
and normal sounds: talking, laughing, music, traffic, TV), then in the **Files** panel on the left create
`my_recordings/scream/` and `my_recordings/not_scream/` and upload them there. Then run this cell.
""")

code(r"""
mine = [(p, 1) for p in Path("my_recordings/scream").glob("*")] + \
       [(p, 0) for p in Path("my_recordings/not_scream").glob("*")]
if not mine:
    print("No recordings uploaded yet: skipping.")
else:
    ys, pb, po = [], [], []
    for path, lab in mine:
        scores, emb = (t.numpy() for t in run_yamnet(load_wav(str(path))))
        ys.append(lab)
        pb.append(int(clip_alarm(baseline_frame(scores)[0])))
        po.append(int(clip_alarm(head.predict(emb, verbose=0).ravel() >= best_t)))
        print(f"{path.name:40s} truth={lab}  yamnet_rule={pb[-1]}  ours={po[-1]}")
    display(pd.DataFrame([report("YAMNet rule (today)", ys, pb), report("Our model", ys, po)]))
""")

md(r"""
## 7. Export for the phone
One TFLite model: **input** 15,600 audio samples (16 kHz, values −1..1) → **outputs** YAMNet's 521 class scores
(still used for glass/gunshot) and our scream probability. Then we check the TFLite file gives the same
numbers as the Keras model.
""")

code(r"""
wave_in = tf.keras.Input(batch_shape=(WIN,), dtype=tf.float32, name="waveform")
yam_scores, yam_emb, _ = yamnet_model(wave_in)
scream_prob = head(yam_emb)
export_model = tf.keras.Model(wave_in, [yam_scores, scream_prob], name="safecircle_audio")

converter = tf.lite.TFLiteConverter.from_keras_model(export_model)
tflite_bytes = converter.convert()
Path("safecircle_audio.tflite").write_bytes(tflite_bytes)
Path("yamnet_labels.txt").write_text("\n".join(class_names))
print(f"Model size: {len(tflite_bytes) / 1e6:.1f} MB")

interp = tf.lite.Interpreter(model_content=tflite_bytes)
interp.allocate_tensors()
inp = interp.get_input_details()[0]
outs = interp.get_output_details()
print("input:", inp["shape"], "| outputs:", [(o["name"], list(o["shape"])) for o in outs])

# Compare TFLite vs Keras on real test audio.
max_diff = 0.0
for path in files[files["split"].eq("test")].sample(20, random_state=SEED)["path"]:
    seg = load_wav(path)[:WIN]
    seg = np.pad(seg, (0, WIN - len(seg)))
    interp.set_tensor(inp["index"], seg); interp.invoke()
    tfl = {int(o["shape"][-1]): interp.get_tensor(o["index"]) for o in outs}  # outputs found by size, not order
    k_scores, k_prob = (t.numpy() for t in export_model(seg))
    max_diff = max(max_diff, float(np.abs(tfl[1] - k_prob).max()), float(np.abs(tfl[521] - k_scores).max()))
print(f"Max difference TFLite vs Keras: {max_diff:.6f} (should be < 0.001)")
""")

code(r"""
import json
summary = dict(threshold=best_t, test_results=results.to_dict("records"),
               data=files.groupby(["split", "source", "label"]).size().reset_index(name="files").to_dict("records"))
Path("scream_metrics.json").write_text(json.dumps(summary, indent=2, default=str))

outputs = ["safecircle_audio.tflite", "yamnet_labels.txt", "scream_metrics.json", "pr_curve.png"]
try:
    from google.colab import files as colab_files
    for f in outputs:
        colab_files.download(f)
except ImportError:  # e.g. running on Kaggle: files appear in the Output panel on the right
    print("Saved in", os.getcwd(), ":", outputs)
""")

md(r"""
## Done 🎉
Send the results table, the false-alarm table, the PR curve and the threshold back to Claude.
The four downloaded files go into the Android project next.
""")

nb = {
    "nbformat": 4,
    "nbformat_minor": 5,
    "metadata": {
        "colab": {"provenance": []},
        "kernelspec": {"name": "python3", "display_name": "Python 3"},
        "language_info": {"name": "python"},
    },
    "cells": [],
}
for i, (kind, src) in enumerate(cells):
    lines = src.split("\n")
    source = [l + "\n" for l in lines[:-1]] + [lines[-1]]
    cell = {"cell_type": kind, "id": f"cell{i:02d}", "metadata": {}, "source": source}
    if kind == "code":
        cell.update(execution_count=None, outputs=[])
    nb["cells"].append(cell)

with open(sys.argv[1], "w", encoding="utf-8") as fh:
    json.dump(nb, fh, indent=1, ensure_ascii=False)
print("wrote", sys.argv[1], len(cells), "cells")
