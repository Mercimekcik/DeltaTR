#version 300 es

// Turns the picture upside down (by 180 degrees, so text isn't mirrored)
precision mediump float;
in vec2 vTexCoord;
uniform sampler2D uTexture;
out vec4 fragColor;

void main() {
    fragColor = texture(uTexture, 1.0 - vTexCoord);
}
