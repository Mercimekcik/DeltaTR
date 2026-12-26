#version 300 es

// Negative of the picture: every color becomes its opposite
precision mediump float;
in vec2 vTexCoord;
uniform sampler2D uTexture;
out vec4 fragColor;

void main() {
    fragColor = vec4(1.0 - texture(uTexture, vTexCoord).rgb, 1.0);
}
