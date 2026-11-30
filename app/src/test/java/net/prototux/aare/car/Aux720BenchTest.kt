package net.prototux.aare.car

import aap_protobuf.service.ServiceOuterClass.Service
import aap_protobuf.service.media.shared.message.MediaCodecTypeOuterClass.MediaCodecType
import aap_protobuf.service.media.sink.MediaSinkServiceOuterClass.MediaSinkService
import aap_protobuf.service.media.sink.message.DisplayTypeOuterClass.DisplayType
import aap_protobuf.service.media.sink.message.VideoCodecResolutionTypeOuterClass.VideoCodecResolutionType
import aap_protobuf.service.media.sink.message.VideoConfigurationOuterClass.VideoConfiguration
import aap_protobuf.service.media.sink.message.VideoFrameRateTypeOuterClass.VideoFrameRateType
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class Aux720BenchTest {
    private fun profile() = VideoConfiguration.newBuilder()
        .setCodecResolution(VideoCodecResolutionType.VIDEO_1280x720)
        .setFrameRate(VideoFrameRateType.VIDEO_FPS_30)
        .setVideoCodecType(MediaCodecType.MEDIA_CODEC_VIDEO_H264_BP)
        .setWidthMargin(256).setHeightMargin(360).build()

    private fun service(id: Int, type: DisplayType, vararg configs: VideoConfiguration): Service =
        Service.newBuilder().setId(id).setMediaSinkService(
            MediaSinkService.newBuilder()
                .setDisplayType(type)
                .setAvailableType(MediaCodecType.MEDIA_CODEC_VIDEO_H264_BP)
                .addAllVideoConfigs(configs.toList())
        ).build()

    @Test fun selectsExactlyOneMatchingAuxiliaryAndLeavesMainAndClusterAlone() {
        val main = service(3, DisplayType.DISPLAY_TYPE_MAIN, profile())
        val cluster = service(4, DisplayType.DISPLAY_TYPE_CLUSTER, profile())
        val aux = service(5, DisplayType.DISPLAY_TYPE_AUXILIARY, profile())
        assertSame(aux, Aux720Bench.select(listOf(main, cluster, aux)))
        assertNull(Aux720Bench.select(listOf(main, cluster)))
    }

    @Test fun refusesMismatchedOrAmbiguousProfiles() {
        val type = DisplayType.DISPLAY_TYPE_AUXILIARY
        assertNull(Aux720Bench.select(listOf(service(5, type, profile().toBuilder().setWidthMargin(0).build()))))
        assertNull(Aux720Bench.select(listOf(service(5, type, profile().toBuilder().setFrameRate(VideoFrameRateType.VIDEO_FPS_60).build()))))
        assertNull(Aux720Bench.select(listOf(service(5, type, profile().toBuilder().clearVideoCodecType().build()))))
        assertNull(Aux720Bench.select(listOf(service(5, type, profile(), profile()))))
        assertNull(Aux720Bench.select(listOf(service(5, type, profile()), service(6, type, profile()))))
    }
}
