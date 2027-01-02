#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D InSampler;
uniform sampler2D DepthSampler;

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

const int STEPS = 14;

void main() {
    vec4 here = texture(InSampler, texCoord);
    float depth = texture(DepthSampler, texCoord).r;
    fragColor = vec4(here.rgb, 1.0);
    // The own hand moves with the camera and stays sharp.
    if (depth > Hand) return;
    vec4 was = Back * vec4(texCoord * 2.0 - 1.0, ZeroToOne > 0.5 ? depth : depth * 2.0 - 1.0, 1.0);
    if (was.w <= 0.0) return;
    vec2 way = (texCoord - (was.xy / was.w * 0.5 + 0.5)) * Length;
    float far = length(way);
    if (far < 0.0004) return;
    way *= min(1.0, 0.2 / far);
    // A little noise instead of visible steps.
    float shift = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
    vec3 sum = here.rgb;
    float count = 1.0;
    for (int i = 0; i < STEPS; i++) {
        vec2 at = texCoord + way * ((float(i) + shift) / float(STEPS) - 0.5);
        if (at != clamp(at, 0.0, 1.0) || texture(DepthSampler, at).r > Hand) continue;
        sum += texture(InSampler, at).rgb;
        count += 1.0;
    }
    fragColor = vec4(sum / count, 1.0);
}
