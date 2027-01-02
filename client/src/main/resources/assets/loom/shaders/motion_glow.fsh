#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D InSampler;
uniform sampler2D BeforeSampler;

layout(std140) uniform LoomMotion {
    mat4 Back;
    float Kept;
    float Length;
    float Hand;
    float ZeroToOne;
    vec4 Shares;
    vec4 Older;
};

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

void main() {
    vec3 now = texture(InSampler, texCoord).rgb;
    vec4 before = texture(BeforeSampler, texCoord);
    vec3 way = now - before.rgb;
    // At least one step of the 256 each time, or traces would stay forever.
    vec3 go = sign(way) * max(abs(way) * (1.0 - Kept), min(abs(way), vec3(1.0 / 255.0)));
    vec3 kept = before.a < 0.5 ? now : before.rgb + go;
    // Only what was brighter stays, like light on a slow film.
    fragColor = vec4(max(now, kept), 1.0);
}
