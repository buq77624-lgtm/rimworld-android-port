using System;

namespace PortMobile
{
    // Only cache slot indices. Each invocation reads current layout, bindings and labels.
    internal sealed class SlotDrawCache
    {
        private readonly Action<int> draw;
        private readonly Action[] slots = new Action[128];
        private static Action Bind(Action<int> draw, int index) => () => draw(index);
        internal SlotDrawCache(Action<int> draw) => this.draw = draw;
        internal Action Get(int index, bool enabled)
        {
            if (!enabled || (uint)index >= slots.Length) return Bind(draw, index);
            return slots[index] ?? (slots[index] = Bind(draw, index));
        }
    }

    internal static class MobilePerformance
    {
        internal static bool Enabled { get; private set; }
        internal static void Start()
        {
            Reload();
            Settings.Changed += Reload;
        }
        private static void Reload()
        {
            Enabled = Settings.Get("mobilePerformance", true);
        }
        internal static void Set(bool enabled)
        {
            Enabled = enabled;
            Settings.Set("mobilePerformance", enabled ? "1" : "0");
        }
    }
}
