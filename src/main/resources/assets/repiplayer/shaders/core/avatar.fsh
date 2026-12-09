#version 150
uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform sampler2D Sampler2;
in vec2 texCoord;
in vec4 vertexColor;
out vec4 fragColor;
void main() {
    vec4 texel = texture(Sampler0, texCoord);
    if (texel.a < 0.15) discard;
    vec3 emission = vec3(0.0);
    if (vertexColor.a > 0.5) {
        vec4 tint = texture(Sampler1, texCoord);
        texel.rgb *= mix(vec3(1), tint.rgb * vec3(0.9433962, 0.52954787, 0.68839884), tint.a);
        vec4 emissive = texture(Sampler2, texCoord);
        emission = emissive.rgb * emissive.a * 0.2488;
    }
    fragColor = vec4(texel.rgb * vertexColor.rgb + emission, 1.0);
}
