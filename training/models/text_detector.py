"""
Text detection head (EAST-inspired) on the shared backbone.
Finds bounding boxes of text regions in game screenshots.

Output model: assets/hawkeye_text_detector.tflite
Input:  [1, 320, 320, 3]
Output: score_map [1, 80, 80, 1]  — pixel-wise text probability
        geo_map  [1, 80, 80, 4]  — (x_offset, y_offset, w, h) per cell
"""

import tensorflow as tf
from backbone import build_backbone, feature_pyramid


def _detection_head(features, name_prefix: str):
    x = features
    for filters in [128, 64, 32]:
        x = tf.keras.layers.Conv2D(filters, 3, padding="same", activation="relu",
                                   name=f"{name_prefix}_conv{filters}")(x)
        x = tf.keras.layers.BatchNormalization()(x)
    return x


def build_text_detector(input_shape=(320, 320, 3)):
    inp, scales = build_backbone(input_shape)
    fpn = feature_pyramid(scales)

    # Use P3 (highest resolution FPN output → 40x40 stride-8)
    head = _detection_head(fpn["P3"], "text_det")

    # Upsample to 80x80 for finer localisation
    head = tf.keras.layers.UpSampling2D(name="upsample")(head)

    score_map = tf.keras.layers.Conv2D(
        1, 1, activation="sigmoid", name="score_map"
    )(head)

    geo_map = tf.keras.layers.Conv2D(
        4, 1, activation="sigmoid", name="geo_map"
    )(head)  # normalized (cx, cy, w, h)

    model = tf.keras.Model(inp, {"score": score_map, "geo": geo_map},
                           name="HawkeyeTextDetector")
    model.compile(
        optimizer=tf.keras.optimizers.Adam(1e-4),
        loss={"score": dice_loss, "geo": tf.keras.losses.Huber()},
        loss_weights={"score": 1.0, "geo": 2.0},
    )
    return model


def dice_loss(y_true, y_pred, smooth=1e-6):
    """Binary Dice loss — better than BCE for sparse text maps."""
    y_true_f = tf.reshape(y_true, [-1])
    y_pred_f = tf.reshape(y_pred, [-1])
    intersection = tf.reduce_sum(y_true_f * y_pred_f)
    return 1.0 - (2.0 * intersection + smooth) / (
        tf.reduce_sum(y_true_f) + tf.reduce_sum(y_pred_f) + smooth
    )


def decode_boxes(score_map, geo_map, score_thresh=0.8, input_size=320):
    """Convert model output → list of (x1,y1,x2,y2) pixel boxes."""
    import numpy as np
    h, w = score_map.shape[:2]
    stride = input_size / h

    boxes = []
    ys, xs = np.where(score_map[:, :, 0] > score_thresh)
    for y, x in zip(ys, xs):
        cx = (x + geo_map[y, x, 0]) * stride
        cy = (y + geo_map[y, x, 1]) * stride
        bw = geo_map[y, x, 2] * input_size
        bh = geo_map[y, x, 3] * input_size
        boxes.append((int(cx - bw / 2), int(cy - bh / 2),
                      int(cx + bw / 2), int(cy + bh / 2)))
    return boxes


if __name__ == "__main__":
    model = build_text_detector()
    model.summary()
