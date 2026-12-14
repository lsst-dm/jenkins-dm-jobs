node('jenkins-manager') {
  dir('jenkins-dm-jobs') {
    checkout([
      $class: 'GitSCM',
      branches: scm.getBranches(),
      userRemoteConfigs: scm.getUserRemoteConfigs(),
    ])
    notify = load 'pipelines/lib/notify.groovy'
    util = load 'pipelines/lib/util.groovy'
    scipipe = util.scipipeConfig() // needed for side effects
    sqre = util.sqreConfig() // needed for side effects
  }
}

notify.wrap {
  util.requireParams([
    'NO_PUSH',
    'SPLENV_REF',
  ])
  def build_stack    = scipipe.build_stack
  def lsstswConfigs  = build_stack.lsstsw_config
  def release        = scipipe.newinstall
  def dockerfile     = release.dockerfile
  def githubRepo     = util.githubSlugToUrl(dockerfile.github_repo)
  def gitRef         = dockerfile.git_ref
  def buildDir       = dockerfile.dir
  def dockerRepo     = release.docker_registry.repo
  def dockerTag      = release.docker_registry.tag
  def dockerdigest   = []

  Boolean noPush         = params.NO_PUSH



  def splenvRef       = params.SPLENV_REF
  String pythonPin    = params.PYTHON_PIN ?: ''
  String pySuffix     = util.pythonPinSuffix(pythonPin)
  def registryTags = [
    dockerTag,
    "latest",
    "$dockerTag-$splenvRef",
  ]
  if (pythonPin) {
    // eg. 9-latest-14.1.0-py314 only: a pinned image must never move the
    // default 9-latest/latest tags that every unpinned consumer FROMs.
    registryTags = ["${dockerTag}-${splenvRef}${pySuffix}"]
  }
  def matrix = [:]
  lsstswConfigs.each{ lsstswConfig ->
    def slug = util.lsstswConfigSlug(lsstswConfig)
    matrix[slug] = {
    def run = {
      stage('checkout') {
        repo = git([
          url: githubRepo,
          branch: gitRef,
        ])
      }

      stage('build and push') {
        def arch = lsstswConfig.display_name.tokenize('-').last()
        def cacheRepo = util.buildcacheRepo('newinstall')
        def metadataFile = '/tmp/build-metadata.json'

        util.setupBuildkitBuilder()

        // The BuildKit registry cache lives in GCP Artifact Registry; --cache-from
        // (and --cache-to on push builds) needs auth even on NO_PUSH validation
        // runs, so authenticate to the cache registry unconditionally.
        // google_archive_registry_sa is a usernamePassword credential, so log in
        // with docker rather than a gcloud key file (gcloud isn't on the agent).
        withCredentials([usernamePassword(
          credentialsId: 'google_archive_registry_sa',
          usernameVariable: 'AR_USER',
          passwordVariable: 'AR_TOKEN',
        )]) {
          sh 'echo $AR_TOKEN | docker login us-central1-docker.pkg.dev -u $AR_USER --password-stdin'
        }

        // GHCR login is only for pushing images, so keep it gated on push.
        if (!noPush) {
          withCredentials([usernamePassword(
            credentialsId: 'rubinobs-dm',
            usernameVariable: 'GHCR_USER',
            passwordVariable: 'GHCR_TOKEN',
          )]) {
            sh 'echo $GHCR_TOKEN | docker login ghcr.io -u $GHCR_USER --password-stdin'
          }
        }

        def buildArgs = [
          '--pull=true',
          "--build-arg LSST_SPLENV_REF=\"${splenvRef}\"",
          "--build-arg LSST_PYTHON_PIN=\"${pythonPin}\"",
          // separate cache per python so a pinned build cannot evict the
          // default build's layers
          util.buildkitCacheArgs(cacheRepo, "${arch}${pySuffix}", !noPush),
          "--metadata-file ${metadataFile}",
        ]

        if (!noPush) {
          buildArgs << '--push'
          registryTags.each { name ->
            buildArgs << "--tag ${dockerRepo}:${name}"
          }
        }

        buildArgs << '.'

        dir(buildDir) {
          sh "docker buildx build ${buildArgs.join(' ')}"
        }

        if (!noPush) {
          def meta = readJSON(file: metadataFile)
          def digest = meta['containerimage.digest']
          dockerdigest.add("${dockerRepo}:${dockerTag}@${digest}")
        }
      } // stage('build and push')
    } // run

    // Slurm agents also carry linux-aarch64 but have no docker.
    util.nodeWrap("${lsstswConfig.label} && !slurm") {
      timeout(time: 4, unit: 'HOURS') {
        run()
      }
    } // util.nodeWrap
    }
  }
  parallel matrix

  def merge = {
    stage('digest') {
      withCredentials([usernamePassword(
        credentialsId: 'rubinobs-dm',
        usernameVariable: 'GHCR_USER',
        passwordVariable: 'GHCR_TOKEN',
      )]) {
        sh 'echo $GHCR_TOKEN | docker login ghcr.io -u $GHCR_USER --password-stdin'
        def digest = dockerdigest.join(' ')
        registryTags.each { name ->
          sh "docker buildx imagetools create -t ${dockerRepo}:${name} ${digest}"
        }
      }
    }
  } // merge
  if (!noPush && !dockerdigest.isEmpty()) {
    util.nodeWrap('linux-64') {
      timeout(time: 1, unit: 'HOURS') {
        merge()
      }
    } // nodeWrap
  }

} // notify.wrap
