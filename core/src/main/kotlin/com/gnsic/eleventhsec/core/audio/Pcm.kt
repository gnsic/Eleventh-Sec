package com.gnsic.eleventhsec.core.audio

/** Çözülmüş, iç içe geçmiş 16 bit ses parçası. [start], kaynağın kendi örnekleme hızında örnek numarasıdır. */
class PcmChunk(val start: Long, val data: ShortArray, val frames: Int, val sampleRate: Int, val channels: Int)

/** Sıralı çözülen ses akışı: uygulamada MediaCodec, testte yapay sinyal. */
interface PcmFeed : AutoCloseable {
    /** [us] anına ya da biraz öncesine konumlanır. */
    fun seek(us: Long)

    /** Sıradaki parça; akış bittiyse null. */
    fun next(): PcmChunk?
}

/** 48 kHz stereo, rastgele erişimli ses. Kaynağın dışı sessizliktir. */
interface PcmSource : AutoCloseable {
    /** [index] örneğinden başlayan [count] örneği [out] dizisine iç içe geçmiş (sol, sağ) yazar. */
    fun read(index: Long, out: FloatArray, count: Int)

    override fun close() = Unit
}
