# Reference Template

For a Language Guide chapter follow the [guide criteria](../../../AGENTS.md#language-guide).
Open with a problem and a complete example. Use concept-specific headings to introduce
each variation, explain its result and show how to diagnose mistakes.

Use the following template for API entries. Replace placeholders before publication.

````markdown
# [Feature Name]

[One sentence definition]

## Syntax

```text
[Formal syntax]
```

## Parameters

| Parameter | Type | Required | Description |
|-----------|------|----------|-------------|
| `param1` | `Type` | Yes | Description |
| `param2` | `Type` | No | Description (default: `value`) |

## Return Value

Returns `Type`. [Description of what it represents]

## Behavior

[Bullet points of key behaviors]

- Behavior 1
- Behavior 2
- Behavior 3

## Examples

### Basic Usage

<code-block lang="text" src="../examples/topic/example-1.re"/>

### [Specific Use Case]

<code-block lang="text" src="../examples/topic/example-2.re"/>

## Edge Cases

| Condition | Behavior |
|-----------|----------|
| [Condition 1] | [What happens] |
| [Condition 2] | [What happens] |

## Errors

| Error Type | Cause | Resolution |
|------------|-------|------------|
| `ErrorType1` | [When this occurs] | [How to handle] |
| `ErrorType2` | [When this occurs] | [How to handle] |

## Related

- [Related feature 1](reference-related1.md)
- [Related feature 2](reference-related2.md)
- [Explanation of underlying concept](explanation-concept.md)

````

## Writing Tips

- Use tables for parameters and options
- Cover supported forms and their limits
- Use consistent format across all reference pages
- Link to explanations for "why" questions
- Include type signatures
