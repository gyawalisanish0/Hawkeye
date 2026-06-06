"""
CRNN text reader — reads the actual characters from a detected text crop.
Handles game numerals, short labels, and status text.

Architecture: CNN feature extractor → BiLSTM → CTC decoder
Output model: assets/hawkeye_text_reader.tflite
Input:  [1, 32, 128, 1]  grayscale text crop (height=32, width=128)
Output: [1, 32, num_chars+1]  CTC logits (32 time steps)
"""

import tensorflow as tf
import numpy as np

# ── Character set ─────────────────────────────────────────────────────────────
# Add any game-specific symbols you need
CHARSET = (
    "0123456789"                   # numbers (most common in games)
    "ABCDEFGHIJKLMNOPQRSTUVWXYZ"   # uppercase labels
    "abcdefghijklmnopqrstuvwxyz"   # lowercase
    "/:+-%.%() "                   # common game punctuation
)
BLANK_IDX = len(CHARSET)          # CTC blank token
NUM_CLASSES = len(CHARSET) + 1

CHAR_TO_IDX = {c: i for i, c in enumerate(CHARSET)}
IDX_TO_CHAR = {i: c for c, i in CHAR_TO_IDX.items()}


def build_cnn_block(x, filters: int, pool: bool = True):
    x = tf.keras.layers.Conv2D(filters, 3, padding="same")(x)
    x = tf.keras.layers.BatchNormalization()(x)
    x = tf.keras.layers.ReLU()(x)
    if pool:
        x = tf.keras.layers.MaxPooling2D((2, 2))(x)
    return x


def build_text_reader(input_shape=(32, 128, 1)):
    """
    CRNN: 7 CNN stages → squeeze height → 2-layer BiLSTM → Dense CTC.
    Keeps width dimension as the time axis for the RNN.
    """
    inp = tf.keras.Input(shape=input_shape, name="text_crop")

    # CNN feature extractor (reduces 32×128 → 1×32 feature map)
    x = build_cnn_block(inp, 32)          # → 16×64
    x = build_cnn_block(x, 64)           # → 8×32
    x = build_cnn_block(x, 128, pool=False)
    x = tf.keras.layers.MaxPooling2D((2, 1))(x)  # → 4×32
    x = build_cnn_block(x, 256, pool=False)
    x = tf.keras.layers.MaxPooling2D((2, 1))(x)  # → 2×32
    x = build_cnn_block(x, 256, pool=False)
    x = tf.keras.layers.MaxPooling2D((2, 1))(x)  # → 1×32

    # Squeeze height → (batch, time=32, channels=256)
    x = tf.keras.layers.Squeeze(axis=1)(x)

    # BiLSTM sequence modelling
    x = tf.keras.layers.Bidirectional(tf.keras.layers.LSTM(128, return_sequences=True))(x)
    x = tf.keras.layers.Bidirectional(tf.keras.layers.LSTM(128, return_sequences=True))(x)

    # Per-timestep character logits
    logits = tf.keras.layers.Dense(NUM_CLASSES, name="logits")(x)

    model = tf.keras.Model(inp, logits, name="HawkeyeTextReader")
    model.compile(
        optimizer=tf.keras.optimizers.Adam(1e-3),
        loss=ctc_loss,
    )
    return model


def ctc_loss(y_true, y_pred):
    """Wrapper so model.compile() works with CTC."""
    batch = tf.shape(y_pred)[0]
    input_length = tf.fill([batch, 1], tf.shape(y_pred)[1])
    label_length = tf.reduce_sum(tf.cast(y_true != -1, tf.int32), axis=-1, keepdims=True)
    return tf.keras.backend.ctc_batch_cost(y_true, y_pred, input_length, label_length)


def decode(logits: np.ndarray) -> str:
    """Greedy CTC decode → string."""
    indices = np.argmax(logits[0], axis=-1)
    chars = []
    prev = None
    for idx in indices:
        if idx != prev and idx != BLANK_IDX:
            chars.append(IDX_TO_CHAR.get(idx, ""))
        prev = idx
    return "".join(chars)


def preprocess_crop(img_bgr) -> np.ndarray:
    """Resize a BGR crop to (32,128,1) float32 in [0,1]."""
    import cv2
    gray = cv2.cvtColor(img_bgr, cv2.COLOR_BGR2GRAY)
    resized = cv2.resize(gray, (128, 32))
    return (resized.astype(np.float32) / 255.0)[np.newaxis, :, :, np.newaxis]


if __name__ == "__main__":
    model = build_text_reader()
    model.summary()
    print(f"Charset size: {NUM_CLASSES} (including CTC blank)")
