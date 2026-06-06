"""
Shared MobileNetV3-Small backbone for all Hawkeye vision models.
Pretrained on ImageNet — fine-tuned per task.
"""

import tensorflow as tf


def build_backbone(input_shape=(320, 320, 3), trainable_from_layer: int = 80):
    """
    Returns (input_tensor, feature_maps) where feature_maps is a dict of
    multi-scale feature tensors from the backbone for use by detection heads.

    trainable_from_layer: freeze all layers before this index (transfer learning).
    """
    base = tf.keras.applications.MobileNetV3Small(
        input_shape=input_shape,
        include_top=False,
        weights="imagenet",
        include_preprocessing=True,
    )
    # Freeze early layers, fine-tune later ones
    for layer in base.layers[:trainable_from_layer]:
        layer.trainable = False

    # Multi-scale feature maps for FPN / detection heads
    scale_outputs = {
        "C3": base.get_layer("expanded_conv_5/Add").output,   # 40x40
        "C4": base.get_layer("expanded_conv_10/Add").output,  # 20x20
        "C5": base.output,                                     # 10x10
    }

    return base.input, scale_outputs


def feature_pyramid(scale_outputs: dict, channels: int = 96):
    """Lightweight FPN to merge multi-scale features."""
    c3, c4, c5 = scale_outputs["C3"], scale_outputs["C4"], scale_outputs["C5"]

    p5 = tf.keras.layers.Conv2D(channels, 1, padding="same", use_bias=False)(c5)
    p5 = tf.keras.layers.BatchNormalization()(p5)

    p4 = tf.keras.layers.Conv2D(channels, 1, padding="same", use_bias=False)(c4)
    p4 = tf.keras.layers.BatchNormalization()(p4)
    p4 = p4 + tf.keras.layers.UpSampling2D()(p5)

    p3 = tf.keras.layers.Conv2D(channels, 1, padding="same", use_bias=False)(c3)
    p3 = tf.keras.layers.BatchNormalization()(p3)
    p3 = p3 + tf.keras.layers.UpSampling2D()(p4)

    return {"P3": p3, "P4": p4, "P5": p5}
