import java.nio.file.Path

node('jenkins-manager') {
  if (params.WIPEOUT) {
    deleteDir()
  }

  dir('jenkins-dm-jobs') {
    checkout([
      $class: 'GitSCM',
      branches: scm.getBranches(),
      userRemoteConfigs: scm.getUserRemoteConfigs(),
    ])
    notify = load 'pipelines/lib/notify.groovy'
    util = load 'pipelines/lib/util.groovy'
    scipipe = util.scipipeConfig()
    sqre = util.sqreConfig()
    ap = util.apVerifyConfig()
  }
}

notify.wrap {
  util.requireParams([
    'REF',
    'DOCKER_IMAGE',
    'ARCHITECTURE',
    'DATASET_REF',
    'NO_PUSH',
    'WIPEOUT',
  ])

  String ref         = params.REF
  String dockerImage = params.DOCKER_IMAGE
  util.requireAllowedImage('DOCKER_IMAGE', dockerImage)
  String architecture = params.ARCHITECTURE
  String datasetRef  = params.DATASET_REF
  Boolean noPush     = params.NO_PUSH
  Boolean wipeout    = params.WIPEOUT

  // run multiple datasets, if defined, in parallel
  def jobConf     = ap
  def jobConfName = 'ap_verify'
  def matrix      = [:]
  def defaults    = jobConf."$jobConfName".defaults
  jobConf."$jobConfName".configs.each { conf ->
    // apply defaults
    conf = defaults + conf
    if (ref) {
      conf.code.git_ref = ref
    } else {
      if (conf.code) {
         conf.code = null
      }
    }
    if (conf.code) {
      conf.code.display_name = displayName(conf.code)
    }
    conf.dataset.display_name = displayName(conf.dataset)
    if (datasetRef) {
      conf.dataset.git_ref = datasetRef
    }

    // note that `:` seems to break python imports and `*` seems to break the
    // butler
    def runSlug = "${datasetSlug(conf)}^${genSlug(conf)}^${codeSlug(conf)}"

    // these configs are used to construct a shell command line; guard against code injection
    if (!(conf.dataset.name ==~ /[\w-.:]+/)) {
      error "Ill-formed dataset name ${conf.dataset.name}"
    }
    if (conf.gen) {
      conf.gen = conf.gen as int
    } else {
      error "Missing gen keyword in ${runSlug}"
    }

    matrix[runSlug] = {
      verifyDataset(
        config: conf,
        dockerImage: dockerImage,
        architecture: architecture,
        // only push if build param & yaml config == true
        squashPush: (!noPush) && conf.squash_push,
        slug: runSlug,
        wipeout: wipeout,
      )
    }
  }

  stage("${jobConfName} matrix") {
    parallel(matrix)
  }
} // notify.wrap

/**
 * Generate a "slug" to describe this dataset including branch name.
 *
 * @param conf Map
 */
def String datasetSlug(Map conf) {
  def ds = conf.dataset
  def slug = "${ds.display_name}-${ds.git_ref.tr('/', '_')}"
  return slug.toLowerCase()
}

/**
 * Generate a "slug" to describe the Middleware generation.
 *
 * @param c Map
 */
def String genSlug(Map conf) {
  def slug = "gen${conf.gen}"
  return slug.toLowerCase()
}

/**
 * Generate a "slug" to describe the verification code including branch name.
 *
 * @param c Map
 */
def String codeSlug(Map conf) {
  def code = conf.code

  def name = 'ap_verify'
  def ref = 'installed'

  if (code) {
    name = code.display_name
  }
  if (code?.github_repo) {
    name = code.name
    ref  = code.git_ref.tr('/', '_')
  }
  def slug = "${name}-${ref}".toLowerCase()
  return slug.toLowerCase()
}

/**
 * `name` to use to refer to dataset/code
 *
 * @param m Map
 */
def String displayName(Map m) {
  m.display_name ?: m.name
}

/**
 * Prepare, execute, and record results of an ap_verify run.
 *
 * @param p Map
 * @param p.config Map Dataset configuration.
 * @param p.dockerImage String
 * @param p.architecture String
 * @param p.squashPush Boolean
 * @param p.slug String Name of dataset.
 * @param p.wipeout Boolean
 */
def void verifyDataset(Map p) {
  util.requireMapKeys(p, [
    'config',
    'dockerImage',
    'architecture',
    'slug',
    'squashPush',
    'wipeout',
  ])

  def conf = p.config
  def ds   = conf.dataset
  def code = conf.code

  // code.name is required in order to build code
  Boolean buildCode = code?.name

  def run = {
    // Pin the inner pod to the matrix entry's arch; without this the aarch64
    // build silently lands on the default x86 pool. Also surfaces the arch in
    // the pod name so the instances are distinguishable.
    def arch = (p.architecture == 'linux-aarch64') ? 'arm64' : 'amd64'

    // Everything -- including reading the image labels -- runs inside ONE pod.
    // The gcloud-cli sidecar (cacheImage) ships crane, which reads the labels
    // straight from the registry, so no outer buildx agent is needed. A single
    // pod also keeps all cloned data on one emptyDir /j (no cross-pod sharing).
    util.insideK8sContainer(
      image: p.dockerImage,
      pull: true,
      arch: arch,
      cacheImage: util.defaultGcloudCliImage(),
    ) {
      def labels = util.imageLabels(p.dockerImage)

      if (!labels.VERSIONDB_MANIFEST_ID) {
        missingDockerLabel 'VERSIONDB_MANIFEST_ID'
      }
      if (!labels.LSST_COMPILER) {
        missingDockerLabel 'LSST_COMPILER'
      }

      String manifestId = labels.VERSIONDB_MANIFEST_ID
      String lsstCompiler = labels.LSST_COMPILER

      // pwd() resolves to the pod's own workspace; the outer dir() context does
      // not carry across the node() boundary insideK8sContainer creates.
      def jobDir           = pwd()
      def datasetDir       = "${jobDir}/datasets/${ds.name}"
      def ciDir            = "${jobDir}/ci-scripts"
      def baseDir          = "${jobDir}/${p.slug}"
      // the code clone needs to be under the long winded path for archiving
      def codeDir          = buildCode ? "${baseDir}/${code.name}" : ''
      def homeDir          = "${baseDir}/home"
      def runDir           = "${baseDir}/run"
      def fakeLsstswDir    = "${baseDir}/lsstsw-fake"

      // empty ephemeral dirs at start of build
      util.emptyDirs([
        homeDir,
        runDir,
      ])

      // stage manifest.txt early so we don't risk a long processing run and
      // then fail setting up to run dispatch_verify.py
      stageFakeLsstsw(
        fakeLsstswDir: fakeLsstswDir,
        manifestId: manifestId,
        archiveDir: jobDir,
      )

      dir(ciDir) {
        util.cloneCiScripts()
      }

      // clone dataset
      dir(datasetDir) {
        timeout(time: ds.clone_timelimit, unit: 'MINUTES') {
          util.checkoutLFS(
            githubSlug: ds.github_repo,
            gitRef: ds.git_ref,
          )
        } // timeout
      } // dir

      // clone code
      if (buildCode) {
        dir(codeDir) {
          timeout(time: code.clone_timelimit, unit: 'MINUTES') {
            // the simplier git step doesn't support 'CleanBeforeCheckout'
            def codeRepoUrl = util.githubSlugToUrl(code.github_repo)
            def codeRef     = code.git_ref

            checkout(
              scm: [
                $class: 'GitSCM',
                branches: [[name: "*/${codeRef}"]],
                doGenerateSubmoduleConfigurations: false,
                extensions: [[$class: 'CleanBeforeCheckout']],
                submoduleCfg: [],
                userRemoteConfigs: [[url: codeRepoUrl]]
              ],
            )
          } // timeout
        } // dir
      }

      if (buildCode) {
        buildAp(
          codeDir: codeDir,
          ciDir: ciDir,
          homeDir: homeDir,
          runSlug: p.slug,
          lsstCompiler: lsstCompiler,
          archiveDir: jobDir,
        )
      }

      runApVerify(
        runDir: runDir,
        dataset: ds,
        gen: conf.gen,
        datasetDir: datasetDir,
        homeDir: homeDir,
        archiveDir: jobDir,
        codeDir: codeDir,
        namespace: p.squashPush ?  "lsst.verify.ap" : "",
        restProxyUrl: p.squashPush ? sqre.sasquatch.url : "",
        pipeline: Path.of(ds.gen3_pipeline.trim()).getFileName().toString(),
        architecture: p.architecture,
      )

      // push results to squash
      if (p.squashPush) {
        switch (conf.gen) {
          case 3:
            // Path is partially hard-coded in ap_verify.
            def gen3Dir = util.joinPath(ds.name, 'repo')
            def collection = 'ap_verify-output'

            def codeRef = buildCode ? code.git_ref : "main"
            util.runVerifyToSasquatch(
              runDir: runDir,
              gen3Dir: gen3Dir,
              collectionName: collection,
              namespace: "lsst.verify.ap",
              datasetName: ds.name,
              sasquatchUrl: sqre.sasquatch.url,
              branchRefs: codeRef,
              pipeline: Path.of(ds.gen3_pipeline.trim()).getFileName().toString(),
              architecture: p.architecture,
              // Visit is not a Sasquatch tag; keep visits from overwriting
              // each other.
              spreadVisits: true,
            )
            break
          default:
            currentBuild.result = 'UNSTABLE'
            echo "Sasquatch upload not supported for Gen ${conf.gen} pipeline framework; skipping"
        }
      }
    } // util.insideK8sContainer
  } // run

  // No outer nodeWrap: the pod IS the agent. Each retry provisions a fresh pod
  // with its own emptyDir workspace, so WIPEOUT is implicit (nothing persists
  // between pods) and there is no outer workspace to deleteDir.
  retry(conf.retries) {
    // total allowed runtime for this "try" including cloning a test data /
    // git-lfs repo
    timeout(time: conf.run_timelimit, unit: 'MINUTES') {
      run()
    } // timeout
  } // retry
} // verifyDataset

/**
 * Build ap_verify
 *
 * @param p Map
 * @param p.homemDir String path to $HOME -- where to put dotfiles
 * @param p.codeDir String path to ap_verify (code)
 * @param p,runSlug String short name to describe this ap_verify run
 * @param p.ciDir String
 * @param p.lsstCompiler String
 * @param p.archiveDir String path from which to archive artifacts
 */
def void buildAp(Map p) {
  util.requireMapKeys(p, [
    'homeDir',
    'codeDir',
    'runSlug',
    'ciDir',
    'lsstCompiler',
    'archiveDir',
  ])

  def run = {
    util.bash '''
      set +o xtrace

      source "${CI_DIR}/ccutils.sh"
      cc::setup_first "$LSST_COMPILER"

      source /opt/lsst/software/stack/loadLSST.bash
      setup -k -r .

      set -o xtrace

      scons
    '''
  }

  withEnv([
    "HOME=${p.homeDir}",
    // keep eups from polluting the jenkins role user dotfiles
    "EUPS_USERDATA=${p.homeDir}/.eups_userdata",
    "CODE_DIR=${p.codeDir}",
    "CI_DIR=${p.ciDir}",
    "LSST_JUNIT_PREFIX=${p.runSlug}",
    "LSST_COMPILER=${p.lsstCompiler}",
  ]) {
    try {
      dir(p.codeDir) {
        run()
      }
    } finally {
      dir(p.archiveDir) {
        util.record([
          "${p.codeDir}/**/*.log",
          "${p.codeDir}/**/*.failed",
          "${p.codeDir}/**/pytest-*.xml",
        ])
        util.junit(["${p.codeDir}/**/pytest-*.xml"])
      }
    } // try
  } // withEnv
}

/**
 * Run ap_verify driver script.
 *
 * @param p Map
 * @param p.runDir String runtime cwd
 * @param p.dataset Map Dataset block in the format of ap_verify.yaml.
 * @param p.gen Integer pipeline generation to run
 * @param p.datasetDir String path to validation dataset
 * @param p.homemDir String path to $HOME -- where to put dotfiles
 * @param p.archiveDir String path from which to archive artifacts
 * @param p.codeDir String path to ap_verify (code)
 * @param p.namespace String Sasquatch namespace
 * @param p.restProxyUrl String Sasquatch REST proxy URL
 * @param p.pipeline String Pipeline file name, recorded with the metrics
 * @param p.architecture String Build architecture, recorded with the metrics

   These are already present under pipeline:
  - BUILD_ID
  - BUILD_URL
  - JOB_NAME
 */
def void runApVerify(Map p) {
  util.requireMapKeys(p, [
    'runDir',
    'dataset',
    'gen',
    'datasetDir',
    'homeDir',
    'archiveDir',
    'codeDir',
    'namespace',
    'restProxyUrl',
    'pipeline',
    'architecture',
  ])

  def run = {
    util.bash '''
      source /opt/lsst/software/stack/loadLSST.bash
      # if CODE_DIR is defined, set that up instead of the default ap_verify
      # product
      echo "This is CODE_DIR ${CODE_DIR}"
      if [[ -n $CODE_DIR ]]; then
        setup -k -r "$CODE_DIR"
      else
        setup ap_verify
      fi

      cd ${DATASET_DIR}
      setup -k -r .

      cd ${RUN_DIR}
      # -p ignored if not -g 3
      extra_args=""
      # deal with NAMESPACE and REST_PROXY_URL being empty strings
      [[ -n "$NAMESPACE" ]] && extra_args+=" -n ${NAMESPACE}"
      [[ -n "$REST_PROXY_URL" ]] && extra_args+=" -u ${REST_PROXY_URL}"
      run_ci_dataset.sh -d ${DATASET_NAME} \
                        -g ${DATASET_GEN} \
                        -p ${DATASET_PIPE} \
                        -e ci_id=$BUILD_ID \
                        -e ci_url=$BUILD_URL \
                        -e ci_name=$JOB_NAME \
                        -e ci_refs=$JOB_REFS \
                        -e pipeline=$JOB_PIPELINE \
                        -e arch=$JOB_ARCH \
                        ${extra_args}
    '''
  }

  // run ap driver script
  withEnv([
    "RUN_DIR=${p.runDir}",
    "DATASET_NAME=${p.dataset.name}",
    "DATASET_GEN=${p.gen}",
    "DATASET_PIPE=${p.dataset.gen3_pipeline}",
    "NAMESPACE=${p.namespace}",
    "REST_PROXY_URL=${p.restProxyUrl}",
    "DATASET_DIR=${p.datasetDir}",
    "HOME=${p.homeDir}",
    "CODE_DIR=${p.codeDir}",
    "JOB_REFS=${p.dataset.refs}",
    "JOB_PIPELINE=${p.pipeline}",
    "JOB_ARCH=${p.architecture}",
  ]) {
    try {
      dir(p.runDir) {
        run()
      }
    } finally {
      dir(p.archiveDir) {
        util.record(util.xz([
          "${p.runDir}/**/*.log",
          "${p.runDir}/**/metricvalue_*/**/*.yaml",
          "${p.runDir}/**/*.db",
        ]))
      }
    } // try
  } // withEnv
} // runApVerify

def void missingDockerLabel(String label) {
  error "docker ${label} label is missing"
}

/**
 * bootstrap a fake lsstsw clone and archive it
 *
 * @param p Map
 * @param p.fakeLsstswDir String path to the "clone"
 * @param p.manifestId String versiondb manifest id
 * @param p.archiveDir String path from which to archive artifacts
 */
def void stageFakeLsstsw(Map p) {
  util.requireMapKeys(p, [
    'fakeLsstswDir',
    'manifestId',
    'archiveDir',
  ])

  try {
    util.createFakeLsstswClone(
      fakeLsstswDir: p.fakeLsstswDir,
      manifestId: p.manifestId,
    )
  } finally {
    dir(p.archiveDir) {
      util.record(["${p.fakeLsstswDir}/**"])
    }
  } // try
} // stageFakeLsstsw
