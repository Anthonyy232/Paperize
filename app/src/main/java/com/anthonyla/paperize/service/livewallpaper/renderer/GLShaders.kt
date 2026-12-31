package com.anthonyla.paperize.service.livewallpaper.renderer

import com.anthonyla.paperize.service.image.BT709_BLUE
import com.anthonyla.paperize.service.image.BT709_GREEN
import com.anthonyla.paperize.service.image.BT709_RED

object GLShaders {

    const val VERTEX_SHADER =
        """
        uniform mat4 u_mvpMatrix;
        attribute vec4 a_position;
        attribute vec2 a_texCoord;
        varying vec2 v_texCoord;
        varying vec2 v_imageCoord;

        void main() {
            gl_Position = u_mvpMatrix * a_position;
            v_texCoord = a_texCoord;
            v_imageCoord = vec2(a_position.x * 0.5 + 0.5, 0.5 - a_position.y * 0.5);
        }
    """

    const val COPY_FRAGMENT_SHADER =
        """
        precision mediump float;
        uniform sampler2D u_texture;
        varying vec2 v_texCoord;

        void main() {
            gl_FragColor = texture2D(u_texture, v_texCoord);
        }
    """

    const val BLUR_FRAGMENT_SHADER =
        """
        precision mediump float;
        uniform sampler2D u_texture;
        uniform vec2 u_resolution;
        uniform vec2 u_direction;
        uniform float u_blurRadius;
        varying vec2 v_texCoord;

        void main() {
            vec2 stepSize = u_direction * u_blurRadius / u_resolution;

            vec4 color = texture2D(u_texture, v_texCoord) * 0.1120;

            color += (texture2D(u_texture, v_texCoord + (-0.5 * stepSize)) +
                      texture2D(u_texture, v_texCoord + (0.5 * stepSize))) * 0.1078;
            color += (texture2D(u_texture, v_texCoord + (-1.0 * stepSize)) +
                      texture2D(u_texture, v_texCoord + (1.0 * stepSize))) * 0.0962;
            color += (texture2D(u_texture, v_texCoord + (-1.5 * stepSize)) +
                      texture2D(u_texture, v_texCoord + (1.5 * stepSize))) * 0.0796;
            color += (texture2D(u_texture, v_texCoord + (-2.0 * stepSize)) +
                      texture2D(u_texture, v_texCoord + (2.0 * stepSize))) * 0.0610;
            color += (texture2D(u_texture, v_texCoord + (-2.5 * stepSize)) +
                      texture2D(u_texture, v_texCoord + (2.5 * stepSize))) * 0.0434;
            color += (texture2D(u_texture, v_texCoord + (-3.0 * stepSize)) +
                      texture2D(u_texture, v_texCoord + (3.0 * stepSize))) * 0.0286;
            color += (texture2D(u_texture, v_texCoord + (-3.5 * stepSize)) +
                      texture2D(u_texture, v_texCoord + (3.5 * stepSize))) * 0.0175;
            color += (texture2D(u_texture, v_texCoord + (-4.0 * stepSize)) +
                      texture2D(u_texture, v_texCoord + (4.0 * stepSize))) * 0.0099;

            gl_FragColor = color;
        }
    """

    const val EFFECTS_FRAGMENT_SHADER =
        """
        precision mediump float;
        uniform sampler2D u_texture;
        uniform float u_alpha;
        uniform float u_darkenFactor;
        uniform float u_vignetteFactor;
        uniform float u_grayscaleFactor;
        uniform float u_adaptiveBrightnessFactor;
        varying vec2 v_texCoord;
        varying vec2 v_imageCoord;

        void main() {
            vec4 color = texture2D(u_texture, v_texCoord);

            color.rgb *= (1.0 - u_darkenFactor);

            if (u_vignetteFactor > 0.0) {
                float t = clamp(length(v_imageCoord - 0.5) * 2.0, 0.0, 1.0);
                float innerDark = smoothstep(0.0, 0.7, t) * 0.1;
                float outerDark = smoothstep(0.7, 1.0, t) * 0.7;
                color.rgb *= (1.0 - (innerDark + outerDark) * u_vignetteFactor);
            }

            float gray = dot(color.rgb, vec3($BT709_RED, $BT709_GREEN, $BT709_BLUE));
            color.rgb = mix(color.rgb, vec3(gray), u_grayscaleFactor);

            color.rgb *= u_adaptiveBrightnessFactor;

            gl_FragColor = vec4(color.rgb, color.a * u_alpha);
        }
    """
}
