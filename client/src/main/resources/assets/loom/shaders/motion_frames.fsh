#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D InSampler;
uniform sampler2D Old0Sampler;
uniform sampler2D Old1Sampler;
uniform sampler2D Old2Sampler;
uniform sampler2D Old3Sampler;
uniform sampler2D Old4Sampler;
uniform sampler2D Old5Sampler;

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
    vec4 sum = vec4(texture(InSampler, texCoord).rgb, 1.0) * Shares.x;
    // Pictures that are not there yet have no alpha and do not count.
    sum += texture(Old0Sampler, texCoord) * Shares.y;
    sum += texture(Old1Sampler, texCoord) * Shares.z;
    sum += texture(Old2Sampler, texCoord) * Shares.w;
    sum += texture(Old3Sampler, texCoord) * Older.x;
    sum += texture(Old4Sampler, texCoord) * Older.y;
    sum += texture(Old5Sampler, texCoord) * Older.z;
    fragColor = vec4(sum.rgb / sum.a, 1.0);
}
