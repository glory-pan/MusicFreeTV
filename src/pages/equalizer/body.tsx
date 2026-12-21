import React, { useCallback, useEffect, useMemo, useState } from "react";
import { StyleSheet, Text, View } from "react-native";
import { TvFocusable } from "@/tv/components";
import { tvFocus } from "@/tv/focusStore";
import { useTvKeys } from "@/tv/provider";
import { IFxState, tvAudioFx } from "@/tv/audioFx";
import rpx from "@/utils/rpx";
import useColors from "@/hooks/useColors";

const GAIN_STEP = 1;
const AMOUNT_STEP = 5;

function formatFreq(freq: number) {
    return freq >= 1000
        ? `${(freq / 1000).toFixed(freq % 1000 === 0 ? 0 : 1)}k`
        : `${freq}`;
}

function formatGain(gain: number) {
    const rounded = Math.round(gain * 10) / 10;
    return `${rounded > 0 ? "+" : ""}${rounded}dB`;
}

/**
 * 电视端音效引擎面板（对应手机 1.0.2 的 DSP 音效引擎）。
 *  - 均衡器：10 段 + 12 个预设
 *  - 音效：11 个可调内置音效 + 强度
 * 遥控器：上下切控件，左右调值（频段 ±1dB、音效强度 ±5），OK 频段归零。
 */
export default function EqualizerBody({ compact }: { compact?: boolean }) {
    const colors = useColors();
    const [state, setState] = useState<IFxState | null>(null);
    const [tab, setTab] = useState<"eq" | "fx">("eq");
    const [loaded, setLoaded] = useState(false);

    const load = useCallback(async () => {
        const result = await tvAudioFx.getState();
        setState(result);
        setLoaded(true);
    }, []);

    useEffect(() => {
        load();
    }, [load]);

    const bands = state?.bands ?? [];
    const presets = state?.presets ?? [];
    const effects = state?.effects ?? [];

    const toggle = useCallback(async () => {
        if (!state) {
            return;
        }
        const next = !state.enabled;
        await tvAudioFx.setEnabled(next);
        setState(prev => (prev ? { ...prev, enabled: next } : prev));
    }, [state]);

    const applyPreset = useCallback(
        async (id: string) => {
            await tvAudioFx.applyPreset(id);
            await load();
        },
        [load],
    );

    const setBand = useCallback(async (index: number, gain: number) => {
        setState(prev => {
            if (!prev) {
                return prev;
            }
            return {
                ...prev,
                enabled: true,
                presetId: "custom",
                bands: prev.bands.map(band =>
                    band.index === index ? { ...band, gain } : band,
                ),
            };
        });
        await tvAudioFx.setBand(index, gain);
    }, []);

    const setEffect = useCallback(
        async (id: string, amount?: number) => {
            const nextAmount = amount ?? state?.effectAmount ?? 60;
            setState(prev =>
                prev
                    ? {
                          ...prev,
                          effectId: id,
                          effectAmount: nextAmount,
                          enabled: id === "off" ? prev.enabled : true,
                      }
                    : prev,
            );
            await tvAudioFx.setEffect(id, nextAmount);
        },
        [state?.effectAmount],
    );

    const reset = useCallback(async () => {
        await tvAudioFx.reset();
        await load();
    }, [load]);

    // 遥控器左右键调值
    useTvKeys((key, action) => {
        if (action !== "down" || (key !== "left" && key !== "right")) {
            return false;
        }
        const name = tvFocus.getFocusedNode()?.debugName ?? "";
        const dir = key === "right" ? 1 : -1;

        if (name.startsWith("fx-band:")) {
            const index = Number(name.split(":")[1]);
            const band = bands.find(item => item.index === index);
            if (!band) {
                return false;
            }
            const next = Math.min(
                band.max,
                Math.max(band.min, Math.round(band.gain) + dir * GAIN_STEP),
            );
            setBand(index, next);
            return true;
        }

        if (name === "fx-amount" && state) {
            const next = Math.min(
                100,
                Math.max(0, state.effectAmount + dir * AMOUNT_STEP),
            );
            setEffect(state.effectId, next);
            return true;
        }

        return false;
    });

    const modeTip = useMemo(() => {
        if (!state) {
            return "";
        }
        if (state.mode === "dsp") {
            return "十段 DSP · 自定义频点 · 带限幅";
        }
        if (state.mode === "legacy") {
            return "系统均衡器映射（老系统不支持自定义频点）";
        }
        return "";
    }, [state]);

    if (loaded && (!state || !state.supported)) {
        return (
            <View style={styles.center}>
                <Text style={styles.tip}>
                    这台电视没有开放音频效果接口，音效引擎起不来。
                </Text>
            </View>
        );
    }

    const spectrumMin = bands.length ? bands[0].min : -12;
    const spectrumMax = bands.length ? bands[0].max : 12;

    return (
        <View style={[styles.wrapper, compact ? styles.wrapperCompact : null]}>
            <View style={styles.topRow}>
                <TvFocusable
                    focusOrder={0}
                    name="fx-tab-eq"
                    style={[
                        styles.tab,
                        {
                            backgroundColor:
                                tab === "eq" ? colors.primary : colors.card,
                        },
                    ]}
                    onPress={() => setTab("eq")}>
                    <Text style={styles.tabText}>均衡器</Text>
                </TvFocusable>
                <TvFocusable
                    focusOrder={1}
                    name="fx-tab-fx"
                    style={[
                        styles.tab,
                        {
                            backgroundColor:
                                tab === "fx" ? colors.primary : colors.card,
                        },
                    ]}
                    onPress={() => setTab("fx")}>
                    <Text style={styles.tabText}>音效</Text>
                </TvFocusable>
                <TvFocusable
                    focusOrder={2}
                    name="fx-switch"
                    style={[
                        styles.mainSwitch,
                        {
                            backgroundColor: state?.enabled
                                ? colors.primary
                                : colors.card,
                        },
                    ]}
                    onPress={toggle}>
                    <Text style={styles.mainSwitchText}>
                        {state?.enabled ? "引擎：已开启" : "引擎：已关闭"}
                    </Text>
                </TvFocusable>
                <TvFocusable
                    focusOrder={3}
                    name="fx-reset"
                    style={[styles.resetBtn, { backgroundColor: colors.card }]}
                    onPress={reset}>
                    <Text style={styles.resetText}>恢复默认</Text>
                </TvFocusable>
            </View>
            <Text style={styles.modeTip}>{modeTip}</Text>

            {tab === "eq" ? (
                <>
                    <Text style={styles.sectionTitle}>预设（12 种）</Text>
                    <View style={styles.presetWrap}>
                        {presets.map((preset, index) => (
                            <TvFocusable
                                key={preset.id}
                                focusOrder={10 + index}
                                name={`fx-preset:${preset.id}`}
                                style={[
                                    styles.presetChip,
                                    {
                                        backgroundColor: colors.card,
                                        borderColor:
                                            state?.presetId === preset.id
                                                ? colors.primary
                                                : "transparent",
                                    },
                                ]}
                                onPress={() => applyPreset(preset.id)}>
                                <Text style={styles.presetText}>
                                    {preset.name}
                                </Text>
                            </TvFocusable>
                        ))}
                    </View>

                    <Text style={styles.sectionTitle}>
                        频段（{bands.length} 段 · 左右键 ±1dB · OK 归零）
                    </Text>
                    <View style={styles.bandWrap}>
                        {bands.map((band, index) => {
                            const ratio =
                                (band.gain - spectrumMin) /
                                (spectrumMax - spectrumMin || 1);
                            return (
                                <TvFocusable
                                    key={band.index}
                                    name={`fx-band:${band.index}`}
                                    focusOrder={40 + index}
                                    style={styles.bandCell}
                                    onPress={() => setBand(band.index, 0)}>
                                    <Text style={styles.bandLabel}>
                                        {formatFreq(band.freq)}
                                    </Text>
                                    <View style={styles.barTrack}>
                                        <View
                                            style={[
                                                styles.barFill,
                                                {
                                                    width: `${Math.min(
                                                        100,
                                                        Math.max(0, ratio * 100),
                                                    )}%`,
                                                    backgroundColor:
                                                        colors.primary,
                                                },
                                            ]}
                                        />
                                    </View>
                                    <Text style={styles.bandValue}>
                                        {formatGain(band.gain)}
                                    </Text>
                                </TvFocusable>
                            );
                        })}
                    </View>
                </>
            ) : (
                <>
                    <Text style={styles.sectionTitle}>
                        内置音效（11 种 · 可调强度）
                    </Text>
                    <View style={styles.presetWrap}>
                        {effects.map((effect, index) => (
                            <TvFocusable
                                key={effect.id}
                                focusOrder={10 + index}
                                name={`fx-effect:${effect.id}`}
                                style={[
                                    styles.presetChip,
                                    {
                                        backgroundColor: colors.card,
                                        borderColor:
                                            state?.effectId === effect.id
                                                ? colors.primary
                                                : "transparent",
                                    },
                                ]}
                                onPress={() => setEffect(effect.id)}>
                                <Text style={styles.presetText}>
                                    {effect.name}
                                </Text>
                            </TvFocusable>
                        ))}
                    </View>

                    <Text style={styles.sectionTitle}>强度（左右键 ±5）</Text>
                    <TvFocusable
                        name="fx-amount"
                        focusOrder={40}
                        style={styles.amountRow}
                        onPress={() => setEffect(state?.effectId ?? "off", 60)}>
                        <View style={styles.barTrack}>
                            <View
                                style={[
                                    styles.barFill,
                                    {
                                        width: `${state?.effectAmount ?? 0}%`,
                                        backgroundColor: colors.primary,
                                    },
                                ]}
                            />
                        </View>
                        <Text style={styles.amountValue}>
                            {state?.effectAmount ?? 0}%
                        </Text>
                    </TvFocusable>
                    <Text style={styles.note}>
                        强度为 0 等同关闭该音效；点“关闭”会整体还原成预设曲线。
                    </Text>
                </>
            )}
        </View>
    );
}

const styles = StyleSheet.create({
    wrapper: {
        width: "100%",
        paddingHorizontal: rpx(24),
        paddingVertical: rpx(4),
    },
    wrapperCompact: { paddingHorizontal: rpx(18) },
    topRow: {
        flexDirection: "row",
        alignItems: "center",
        gap: rpx(10),
        marginBottom: rpx(6),
    },
    tab: {
        width: rpx(118),
        height: rpx(52),
        borderRadius: rpx(12),
        alignItems: "center",
        justifyContent: "center",
    },
    tabText: { fontSize: rpx(24), color: "#fff" },
    mainSwitch: {
        flexGrow: 1,
        height: rpx(52),
        borderRadius: rpx(12),
        alignItems: "center",
        justifyContent: "center",
    },
    mainSwitchText: { fontSize: rpx(24), color: "#fff" },
    resetBtn: {
        width: rpx(150),
        height: rpx(52),
        borderRadius: rpx(12),
        alignItems: "center",
        justifyContent: "center",
    },
    resetText: { fontSize: rpx(22), color: "#e6edf5" },
    modeTip: { fontSize: rpx(19), color: "#8b98a9", marginBottom: rpx(4) },
    sectionTitle: {
        fontSize: rpx(22),
        color: "#9fb0c4",
        marginTop: rpx(8),
        marginBottom: rpx(6),
    },
    presetWrap: { flexDirection: "row", flexWrap: "wrap", gap: rpx(8) },
    presetChip: {
        minWidth: rpx(118),
        height: rpx(46),
        borderRadius: rpx(12),
        borderWidth: rpx(2),
        alignItems: "center",
        justifyContent: "center",
        paddingHorizontal: rpx(12),
    },
    presetText: { fontSize: rpx(21), color: "#e6edf5" },
    bandWrap: { flexDirection: "row", flexWrap: "wrap", gap: rpx(6) },
    bandCell: {
        width: "48%",
        height: rpx(46),
        flexDirection: "row",
        alignItems: "center",
        borderRadius: rpx(10),
        paddingHorizontal: rpx(8),
        backgroundColor: "rgba(255,255,255,0.05)",
    },
    bandLabel: { width: rpx(64), fontSize: rpx(19), color: "#9fb0c4" },
    barTrack: {
        flex: 1,
        height: rpx(8),
        borderRadius: rpx(4),
        backgroundColor: "rgba(255,255,255,0.12)",
        marginHorizontal: rpx(8),
    },
    barFill: { height: rpx(8), borderRadius: rpx(4) },
    bandValue: {
        width: rpx(70),
        textAlign: "right",
        fontSize: rpx(19),
        color: "#e6edf5",
    },
    amountRow: {
        flexDirection: "row",
        alignItems: "center",
        height: rpx(46),
        borderRadius: rpx(10),
        paddingHorizontal: rpx(10),
        backgroundColor: "rgba(255,255,255,0.05)",
    },
    amountValue: {
        width: rpx(70),
        textAlign: "right",
        fontSize: rpx(20),
        color: "#e6edf5",
    },
    note: { fontSize: rpx(18), color: "#7b8798", marginTop: rpx(6) },
    tip: { fontSize: rpx(20), color: "#8b98a9", marginTop: rpx(10) },
    center: { flex: 1, alignItems: "center", justifyContent: "center" },
});
