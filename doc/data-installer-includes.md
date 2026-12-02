# Data installer JSON includes

A data set (`install/data/*.json`) can reference JSON kept in other resources instead of copying
it. Typical use: many objects share the same blocks of configuration, and each object names the
blocks it uses.

## Syntax

- **Whole value:** a string value that is exactly `"${json:<location>}"` is replaced by the JSON in
  that resource: an object, an array or a scalar.
- **Merge:** an object's `"$include"` (one location or a list of them) merges the JSON objects in
  those resources into the object, in list order. A property written in the object itself replaces
  an included one.

```json
{
	"code": "group-a",
	"settings": "${json:classpath:install/blocks/settings-v2.json}",
	"limits": {
		"$include": ["classpath:install/blocks/limits-base-v3.json", "classpath:install/blocks/limits-regional-v1.json"],
		"limits.maximum": 0.4
	}
}
```

Locations are Spring resource locations, like `${resource:...}`. Keep included files outside
`install/data`: everything there is installed as a data set.

## Rules

- Included resources go through the same `${resource:...}` and `${property:...}` substitution as data
  sets, and may include other resources.
- Any of these **fails the whole data set**: a missing resource, a resource that is not JSON, two
  includes defining the same property, an `"$include"` of something that is not an object, an
  include cycle (the same resource, however its location is spelled), includes nested more than 32
  levels deep, or a `${json:...}` that is only part of a string. Nothing in that data set is
  installed (part of an object would be worse than none of it). The failure is logged as an error
  naming the data set and the reason (a data set that uses includes and is not valid JSON at all is
  reported the same way). The other data sets are still installed.
- A data set whose own text contains neither `$include` nor `${json:` is installed from its exact
  text, as before, even if `${resource:...}` or `${property:...}` insert such text into it. One that
  does is parsed and written again before installation, and then text those placeholders inserted is
  read as includes too: keep `${json:` and `"$include"` out of inserted values in such data sets.
- Includes are resolved before installation, so an object is installed with the content of its
  included resources at that moment. Changing a shared resource changes every object that includes
  it on the next installation.
