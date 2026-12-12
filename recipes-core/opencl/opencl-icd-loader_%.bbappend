# The Adreno ICD (qcom-adreno-cl) is installed explicitly; the default
# recommendation resolves to mesa as well, which we do not ship.
RRECOMMENDS:${PN}:remove = "virtual-opencl-icd"
