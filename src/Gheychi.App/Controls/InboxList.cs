using Avalonia.Controls;

namespace Gheychi.App.Controls;

/// <summary>Reuses the inbox row and its bindings when it scrolls out of view.</summary>
internal sealed class InboxList : ItemsControl
{
    protected override Type StyleKeyOverride => typeof(ItemsControl);

    protected override bool NeedsContainerOverride(object? item, int index, out object? recycleKey)
    {
        recycleKey = ItemTemplate;
        return true;
    }

    protected override Control CreateContainerForItemOverride(object? item, int index, object? recycleKey) =>
        new Border
        {
            // The outer border provides the drag highlight without overriding the row's selection background.
            Child = ItemTemplate?.Build(item) ?? throw new InvalidOperationException("An inbox row template is required.")
        };

    protected override void PrepareContainerForItemOverride(Control container, object? item, int index) =>
        container.DataContext = item;

    // Keep the old context until the row is reused so its bindings update only once.
    protected override void ClearContainerForItemOverride(Control container)
    {
    }
}
